package smallthingz.ui.components

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.pm.ApplicationInfo
import android.graphics.Rect
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.ScrollView
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.LooperMode
import smallthingz.ui.reverb.ReverbGlyphView
import smallthingz.ui.reverb.ReverbIcon
import smallthingz.ui.text.NativeTypography
import smallthingz.ui.text.NativeTypographyRole
import smallthingz.ui.text.font.createFontFamilyResolver
import smallthingz.ui.unit.Density

@RunWith(RobolectricTestRunner::class)
@Config(application=Application::class,sdk=[35],qualifiers="w360dp-h640dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
class NativeMenuRowWidthHostTest {
    @Test fun actualMenuRowsRetainMeasuredIconTextAndActivationBounds() {
        val owner=Robolectric.buildActivity(Activity::class.java).setup().visible()
        val activity=owner.get()
        activity.applicationInfo.flags=activity.applicationInfo.flags or ApplicationInfo.FLAG_SUPPORTS_RTL
        try {
            val root=FrameLayout(activity)
            activity.setContentView(root)
            owner.windowFocusChanged(true)
            val scroll=ScrollView(activity).apply{isVerticalScrollBarEnabled=false}
            root.addView(scroll,FrameLayout.LayoutParams(-1,-1))
            val scheme=NativeColorScheme.fallback(false)
            val palette=NativeAnchoredMenuRecipe.Default.colors(scheme)
            val typography=NativeTypography.Default
            val style=typography[NativeTypographyRole.BODY_LARGE]
            val detailStyle=typography[NativeTypographyRole.BODY_SMALL]
            val icons=object:NativeCheckableMenuIcons<ReverbIcon>{
                override val check=ReverbIcon.Check
                override fun create(context:Context,icon:ReverbIcon,color:Int)=ReverbGlyphView(context,icon,color)
                override fun bind(view:View,icon:ReverbIcon,color:Int)=(view as ReverbGlyphView).bind(icon,color)
                override fun checkState(icon:ReverbIcon)=when(icon){
                    ReverbIcon.Checked->NativeMenuCheckState(true)
                    ReverbIcon.Unchecked->NativeMenuCheckState(false)
                    else->null
                }
            }
            val column=NativeMenuColumn(activity,style,Density(1f),createFontFamilyResolver(activity),icons){false}
            scroll.addView(column,FrameLayout.LayoutParams(-1,-2))
            val calls=mutableListOf<String>()
            val labels=listOf("Open","Chosen","Check","Disabled","Details")
            val bound=listOf(ReverbIcon.Settings,ReverbIcon.Settings,ReverbIcon.Checked,ReverbIcon.Unchecked,ReverbIcon.Settings)
            column.bindActions(labels.zip(bound).map{(label,icon)->
                NativeMenuAction(label,icon,enabled=label!="Disabled",ownerKey=label){calls+=label}.resolve(scheme)
            },palette)
            val rows=column.rows.toList()
            rows[1].bind("Chosen",true,palette,ownerKey="chosen"){calls+="Chosen"}
            rows[4].bindContent("Details","More",detailStyle,ReverbIcon.Settings,true,palette,twoLineTitle=true){calls+="Details"}
            val iconOwners=rows.map{it.getChildAt(1)}
            val textOwners=rows.map{it.getChildAt(0)}
            val detail=rows[4].getChildAt(2)
            try {
                for(direction in listOf(View.LAYOUT_DIRECTION_LTR,View.LAYOUT_DIRECTION_RTL)){
                    column.layoutDirection=direction
                    val rtl=direction==View.LAYOUT_DIRECTION_RTL
                    var wide:List<List<Rect>>?=null
                    for(width in listOf(280,112,80,40,20,0,280)){
                        root.measure(exact(width),exact(640));root.layout(0,0,width,640)
                        val before=calls.size
                        val geometry=rows.mapIndexed{index,row->
                            assertSame(iconOwners[index],row.getChildAt(1))
                            assertSame(textOwners[index],row.getChildAt(0))
                            assertEquals(direction,row.layoutDirection)
                            assertEquals(width,row.width)
                            val text=textOwners[index]
                            val icon=iconOwners[index]
                            val textBox=bounds(text)
                            val iconBox=bounds(icon)
                            assertInside(row,textBox)
                            assertInside(row,iconBox) // includes intentionally invisible unchecked reserve
                            assertEquals(minOf(24,width),icon.width)
                            assertEquals(minOf(24,width),icon.height)
                            assertTrue(row.height>=48)
                            val leading=index==0||index==4
                            if(leading==!rtl)assertTrue("Leading/check slot overlaps text",iconBox.right<=textBox.left)
                            else assertTrue("Trailing/check slot overlaps text",textBox.right<=iconBox.left)
                            if(width>=40)assertTrue("Visible text has space at width=$width",text.width>0)
                            if(width>=112) {
                                val inset=if(leading)12 else 16
                                if(leading==!rtl)assertEquals(inset,iconBox.left) else assertEquals(inset,width-iconBox.right)
                                if(leading)assertEquals(12,if(rtl)iconBox.left-textBox.right else textBox.left-iconBox.right)
                            }
                            if(index==4){
                                assertSame(detail,row.getChildAt(2))
                                val detailBox=bounds(detail)
                                assertInside(row,detailBox)
                                assertTrue(detailBox.top>=textBox.bottom)
                                if(leading==!rtl)assertTrue(iconBox.right<=detailBox.left)
                                else assertTrue(detailBox.right<=iconBox.left)
                            }
                            val node=row.createAccessibilityNodeInfo()
                            try{
                                assertEquals(index!=3,node.isEnabled)
                                assertEquals(index==1,node.isSelected)
                                assertEquals(index==2||index==3,node.isCheckable)
                                assertEquals(index==2,node.isChecked)
                            }finally{node.recycle()}
                            if(width>=40){
                                scroll.scrollTo(0,row.top)
                                val tapBox=Rect(0,0,row.width,row.height).also{root.offsetDescendantRectToMyCoords(row,it)}
                                assertTrue(row.getGlobalVisibleRect(Rect()))
                                tap(root,tapBox.exactCenterX(),tapBox.top+minOf(24f,row.height/2f))
                            }
                            listOf(textBox,iconBox)+if(index==4)listOf(bounds(detail)) else emptyList()
                        }
                        if(width==280){if(wide==null)wide=geometry else assertEquals(wide,geometry)}
                        assertEquals(if(width>=40)listOf("Open","Chosen","Check","Details") else emptyList(),calls.drop(before))
                    }
                }
                // Source admission closes the real row action without changing view identity.
                column.rowInputAllowed={false}
                assertFalse(rows[0].performClick())
                column.rowInputAllowed={true}
                assertTrue(rows[0].performClick())
                assertEquals("Open",calls.last())
            }finally{column.close()}
        }finally{owner.pause().stop().destroy()}
    }
    private fun bounds(view:View)=Rect(view.left,view.top,view.right,view.bottom)
    private fun assertInside(row:View,rect:Rect){
        assertTrue("Child $rect outside ${row.width}×${row.height}",rect.left>=0&&rect.right<=row.width&&
            rect.top>=0&&rect.bottom<=row.height)
    }
    private fun exact(n:Int)=View.MeasureSpec.makeMeasureSpec(n,View.MeasureSpec.EXACTLY)
    private fun tap(target:View,x:Float,y:Float){
        val down=SystemClock.uptimeMillis()
        for(kind in listOf(MotionEvent.ACTION_DOWN,MotionEvent.ACTION_UP)){
            val pointer=MotionEvent.PointerProperties().apply{id=0;toolType=MotionEvent.TOOL_TYPE_FINGER}
            val coords=MotionEvent.PointerCoords().apply{this.x=x;this.y=y;pressure=1f;size=1f}
            val event=MotionEvent.obtain(down,SystemClock.uptimeMillis(),kind,1,arrayOf(pointer),arrayOf(coords),0,0,1f,1f,0,0,InputDevice.SOURCE_TOUCHSCREEN,0)
            try{target.dispatchTouchEvent(event)}finally{event.recycle()}
        }
    }
}
