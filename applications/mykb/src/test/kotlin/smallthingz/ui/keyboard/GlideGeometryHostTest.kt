package smallthingz.ui.keyboard

import android.app.Activity
import android.app.Application
import android.view.MotionEvent
import android.view.View
import android.widget.LinearLayout
import kotlin.math.abs
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode

@RunWith(RobolectricTestRunner::class)
@Config(application=Application::class,sdk=[35],qualifiers="w640dp-h480dp-mdpi")
@LooperMode(LooperMode.Mode.PAUSED)
class GlideGeometryHostTest {
    @Test fun mountedNormalSplitAndFloatingRawAndHistoricalSamplesMatchOriginalGeometry(){
        for((width,gap) in listOf(520 to 0,520 to 52,350 to 26)){
            val controller=Robolectric.buildActivity(Activity::class.java).setup()
            try {
                val activity=controller.get()
                val board=Surface(Ui(activity))
                activity.setContentView(board)
                val keys=mutableListOf<Face>()
                for((rowIndex,letters) in Qwerty.letters.withIndex()){
                    val row=LinearLayout(activity)
                    board.addView(row,-1,56+rowIndex*3)
                    for((i,label) in letters.withIndex()){
                        if(i==letters.length/2 && gap>0)row.addView(View(activity),gap,-1)
                        val face=Face(board.ui,label.toString())
                        board.attach(face,{}, {}, {})
                        row.addView(face,LinearLayout.LayoutParams(0,-1,1f))
                        keys.add(face)
                    }
                }
                board.measure(View.MeasureSpec.makeMeasureSpec(width,View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(180,View.MeasureSpec.EXACTLY))
                board.layout(0,0,width,180)
                fun center(key:Face):Pair<Float,Float>{
                    val row=key.parent as View
                    return row.left+key.left+key.width*.5f to row.top+key.top+key.height*.5f
                }
                fun original(x:Float,y:Float):Pair<Double,Double>{
                    val row=keys.minByOrNull{abs((it.parent as View).top+it.height*.5f-y)}!!.parent as View
                    val selected=keys.filter{it.parent==row}
                    val index=selected.indexOfFirst{x<row.left+it.left+it.width*.5}.let{if(it<0)selected.lastIndex else it.coerceAtLeast(1)}
                    fun mid(k:Face)=row.left+k.left+k.width*.5
                    val a=mid(selected[index-1])
                    val top=keys.first().parent as View
                    return (10-selected.size)*.5+index-1+(x-a)/(mid(selected[index])-a).coerceAtLeast(1.0) to
                        ((y-top.top)/top.height.toDouble()-.5)
                }
                val samples=listOf(center(keys.first()),center(keys[13]),center(keys.last()),center(keys.last()).let{it.first+5 to it.second})
                var result:List<Pair<Double,Double>>?=null
                board.stroke={result=it}
                val down=1000L
                fun event(action:Int,index:Int)=MotionEvent.obtain(down,down+index*40,action,samples[index].first,samples[index].second,0)
                event(MotionEvent.ACTION_DOWN,0).let{board.dispatchTouchEvent(it);it.recycle()}
                event(MotionEvent.ACTION_MOVE,1).let{
                    it.addBatch(down+80,samples[2].first,samples[2].second,1f,1f,0)
                    board.dispatchTouchEvent(it);it.recycle()
                }
                event(MotionEvent.ACTION_UP,3).let{board.dispatchTouchEvent(it);it.recycle()}
                val actual=checkNotNull(result)
                assertEquals(samples.size,actual.size)
                assertEquals(listOf(1000L,1040L,1080L,1120L),board.times)
                samples.forEachIndexed{i,(x,y)->
                    val expected=original(x,y)
                    assertEquals(expected.first.toRawBits(),actual[i].first.toRawBits())
                    assertEquals(expected.second.toRawBits(),actual[i].second.toRawBits())
                }
            } finally { controller.pause().stop().destroy() }
        }
    }
}
