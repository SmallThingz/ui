package smallthingz.ui.animation.view

import android.app.Activity
import android.app.Application
import android.view.View
import android.widget.FrameLayout
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode

@RunWith(RobolectricTestRunner::class)
@Config(application=Application::class,sdk=[35])
@LooperMode(LooperMode.Mode.PAUSED)
class ViewColorTransitionFixedArityHostTest {
    private fun fixed(owner:ViewColorTransition,colors:IntArray){
        when(colors.size){
            1->owner.retarget(colors[0])
            2->owner.retarget(colors[0],colors[1])
            3->owner.retarget(colors[0],colors[1],colors[2])
            else->error("fixture only")
        }
    }
    private fun assertColors(owner:ViewColorTransition,expected:IntArray){
        for(i in expected.indices)assertEquals(expected[i],owner.color(i))
    }
    @Test fun settledFixedTuplesDoNotPublishReadScaleOrInvalidateAndExistingVarargAgrees(){
        val controller=Robolectric.buildActivity(Activity::class.java).setup()
        try{
            val activity=controller.get()
            val host=FrameLayout(activity)
            activity.setContentView(host)
            for(size in 1..3){
                val view=View(activity)
                host.addView(view,32,32)
                assertTrue(view.isAttachedToWindow);assertTrue(view.isShown)
                val first=IntArray(size){0xFF000000.toInt()+it}
                val next=IntArray(size){0xFFFFFFFF.toInt()-it}
                var published=0
                var reads=0
                var scale=1f
                ViewColorTransition(view,first,{published++},{reads++;scale}).use{owner->
                    repeat(1024){
                        shadowOf(view).clearWasInvalidated()
                        fixed(owner,first)
                        assertFalse(shadowOf(view).wasInvalidated())
                    }
                    assertEquals(0,published);assertEquals(0,reads)
                    owner.retarget(*first) // Old vararg ABI still admits the same no-op.
                    assertEquals(0,published);assertEquals(0,reads)
                    fixed(owner,next)
                    assertEquals(1,published);assertEquals(1,reads)
                    // An equal target while running must still consume the scale
                    // change and snap the original animation to its exact endpoint.
                    scale=0f
                    fixed(owner,next)
                    assertColors(owner,next);assertEquals(2,published);assertEquals(2,reads)
                    assertFalse(owner.isInterpolating)
                    repeat(1024){fixed(owner,next)}
                    assertEquals(2,published);assertEquals(2,reads)
                    owner.retarget(*first)
                    assertColors(owner,first);assertEquals(3,published);assertEquals(3,reads)
                }
                host.removeView(view)
            }
        }finally{controller.pause().stop().destroy()}
    }
    @Test fun wrongSizeClosedOwnerAndHiddenDetachKeepExistingContract(){
        val controller=Robolectric.buildActivity(Activity::class.java).setup()
        try{
            val activity=controller.get()
            val host=FrameLayout(activity)
            activity.setContentView(host)
            val view=View(activity)
            host.addView(view,32,32)
            val first=intArrayOf(0xFF000000.toInt(),0xFFFFFFFF.toInt())
            val next=first.reversedArray()
            var published=0
            var reads=0
            val owner=ViewColorTransition(view,first,{published++},{reads++;1f})
            owner.use{
                fixed(owner,next)
                assertThrows(IllegalArgumentException::class.java){owner.retarget(next[0])}
                assertThrows(IllegalArgumentException::class.java){owner.retarget(next[0],next[1],0)}
                assertThrows(IllegalArgumentException::class.java){owner.retarget(*intArrayOf(next[0]))}
                assertEquals(1,published);assertEquals(1,reads)
                // Detach snaps the exact original target and retires animation.
                host.removeView(view)
                assertColors(owner,next);assertEquals(2,published);assertFalse(owner.isInterpolating)
                fixed(owner,next)
                assertEquals(2,published);assertEquals(1,reads)
                fixed(owner,first)
                assertColors(owner,first);assertEquals(3,published);assertEquals(2,reads)
            }
            // Closed owners ignore even malformed tuple sizes just as vararg did.
            owner.retarget(0)
            owner.retarget(0,1,2)
            owner.retarget(*intArrayOf(0))
            assertEquals(3,published);assertEquals(2,reads)
        }finally{controller.pause().stop().destroy()}
    }
}
