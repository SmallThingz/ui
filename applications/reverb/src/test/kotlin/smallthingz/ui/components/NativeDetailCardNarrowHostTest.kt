package smallthingz.ui.components

import android.app.Activity
import android.app.Application
import android.content.pm.ApplicationInfo
import android.graphics.Rect
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.core.view.ViewCompat
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.LooperMode
import smallthingz.ui.reverb.ReverbDesign
import smallthingz.ui.reverb.ReverbEnvironment
import smallthingz.ui.reverb.ReverbGlyphView
import smallthingz.ui.reverb.ReverbIcon
import smallthingz.ui.reverb.ReverbStandardIconButtonView
import smallthingz.ui.reverb.onboarding.OnboardingBufferRow
import smallthingz.ui.reverb.onboarding.OnboardingPageTypography
import smallthingz.ui.text.NativeTypographyRole
import smallthingz.ui.text.view.ParagraphView

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class,sdk = [35],qualifiers = "w360dp-h640dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
class NativeDetailCardNarrowHostTest {
    @Test fun independentPermissionAccessoryAndReservedBodyStayInsideRetainedCard() = withActivity { activity, root ->
        val theme = ReverbDesign.theme(activity,false)
        val typography = theme.appearance.typography
        val style = NativeDetailCardStyle()
        val glyph = ReverbGlyphView(activity,ReverbIcon.Settings,theme.palette.ink)
        val marker = NativeDetailCardMarker(activity,typography[NativeTypographyRole.TITLE_MEDIUM],
            theme.density,theme.fontResolver,style,glyph=glyph)
        val manage = ReverbStandardIconButtonView(activity,ReverbEnvironment(theme),{root})
        var requested = 0
        manage.bind(ReverbEnvironment(theme),ReverbIcon.Settings,"Review",true,theme.palette.ink,theme.palette.ink) { requested++ }
        val status = "Pending review"
        val row = NativePermissionRow(activity,typography[NativeTypographyRole.TITLE_MEDIUM],
            typography[NativeTypographyRole.BODY_MEDIUM],theme.density,theme.fontResolver,marker,manage,
            independentAccessory=true,inputRoot={root},style=style,reservedBodyText=status)
        root.addView(row,FrameLayout.LayoutParams(-1,-2))
        val leaf = manage.visual
        val semantics = row.mergedRowAccessibility
        val role = semantics.roleView
        for (direction in listOf(View.LAYOUT_DIRECTION_LTR,View.LAYOUT_DIRECTION_RTL)) {
            row.layoutDirection = direction
            var wide: List<Rect>? = null
            for(width in listOf(320,80,60,40,0,320)) {
                row.bindPermission("Permission",status,false,status,theme.palette)
                layout(root,width)
                assertEquals(direction,row.layoutDirection)
                assertSame(semantics,row.mergedRowAccessibility)
                assertSame(role,semantics.roleView)
                assertEquals(listOf(row.getChildAt(1),row.getChildAt(2),manage),semantics.sourceOrderedChildren())
                assertEquals(status,ViewCompat.getStateDescription(row))
                val current = verify(row,marker.view,manage,width,48)
                assertSame(leaf,manage.visual)
                assertInside(row,glyph)
                assertInside(row,leaf)
                assertEquals(if(width>=48)40 else width,leaf.width)
                assertEquals(if(width>=48)40 else width,leaf.height)
                if(width==320) { if(wide==null) wide=current else assertEquals(wide,current) }
                val before = row.height
                row.bindPermission("Permission",null,true,"Allowed",theme.palette)
                layout(root,width)
                assertEquals("Reserved pending body geometry survives status changes",before,row.height)
                assertEquals(current,verify(row,marker.view,manage,width,48))
                assertFalse(row.canRequestNow)
                assertEquals(listOf(row.getChildAt(1),manage),semantics.sourceOrderedChildren())
                assertEquals("Allowed",ViewCompat.getStateDescription(row))
                if(width>=40) {
                    val node=checkNotNull(row.createAccessibilityNodeInfo())
                    try {
                        assertEquals("Permission",node.contentDescription.toString())
                        assertEquals("Allowed",node.stateDescription.toString())
                        assertFalse(node.isClickable)
                    } finally { node.recycle() }
                    val old=requested
                    val bounds=relative(root,leaf)
                    tap(root,bounds.exactCenterX(),bounds.exactCenterY())
                    assertEquals(old+1,requested)
                }
            }
        }
    }

    @Test fun onboardingSwitchAndRowIdentityStayInsideRetainedCard() = withActivity { activity, root ->
        val theme = ReverbDesign.theme(activity,false)
        val t=theme.appearance.typography
        val typography=OnboardingPageTypography(t[NativeTypographyRole.HEADLINE_MEDIUM],
            t[NativeTypographyRole.TITLE_MEDIUM],t[NativeTypographyRole.BODY_LARGE],
            t[NativeTypographyRole.BODY_MEDIUM],t[NativeTypographyRole.BODY_SMALL])
        val row=OnboardingBufferRow(activity,typography,theme.density,theme.fontResolver,ReverbIcon.Settings,
            theme.palette,{root},NativeDetailCardStyle())
        var changed=0
        row.onActivate={changed++}
        row.bind("Buffer","Keep the active buffer",true,true,true,theme.palette)
        root.addView(row,FrameLayout.LayoutParams(-1,-2))
        val marker=row.getChildAt(0)
        val toggle=row.getChildAt(3) as NativeMaterialSwitchView
        val semantics=row.mergedRowAccessibility
        val role=semantics.roleView
        for(direction in listOf(View.LAYOUT_DIRECTION_LTR,View.LAYOUT_DIRECTION_RTL)){
            row.layoutDirection=direction
            var wide: List<Rect>?=null
            for(width in listOf(320,80,60,40,0,320)){
                layout(root,width)
                val geometry=verify(row,marker,toggle,width,52)
                assertSame(toggle,row.getChildAt(3))
                assertSame(semantics,row.mergedRowAccessibility)
                assertSame(role,semantics.roleView)
                assertEquals(listOf(row.getChildAt(1),row.getChildAt(2)),semantics.sourceOrderedChildren())
                assertEquals(activity.getString(smallthingz.ui.R.string.state_on),ViewCompat.getStateDescription(row))
                assertEquals(row.width,role.width)
                assertEquals(row.height,role.height)
                assertEquals(minOf(32,width),toggle.height)
                if(width==320){if(wide==null)wide=geometry else assertEquals(wide,geometry)}
                if(width>=40){
                    val old=changed
                    // The decorative marker is a group surface that owns
                    // its background touch dispatch; the actual row action
                    // is exercised through the ordinary label region.
                    val bounds=relative(root,row.getChildAt(1))
                    tap(root,bounds.exactCenterX(),bounds.exactCenterY())
                    assertEquals(old+1,changed)
                }
            }
        }
    }

    private fun verify(row:NativeDetailCardRow,marker:View,trailing:View,width:Int,nominalTrail:Int):List<Rect>{
        assertEquals(width,row.width)
        assertSame(marker,row.getChildAt(0)); assertSame(trailing,row.getChildAt(3))
        val title=row.getChildAt(1) as ParagraphView
        val body=row.getChildAt(2) as ParagraphView
        for(view in listOf(marker,trailing,title,body)) if(view.visibility==View.VISIBLE) assertInside(row,view)
        assertEquals(minOf(44,width),marker.width)
        assertEquals(minOf(44,width),marker.height)
        assertEquals(minOf(nominalTrail,width),trailing.width)
        val markerBounds=relative(row,marker)
        val trailingBounds=relative(row,trailing)
        assertFalse(Rect.intersects(markerBounds,trailingBounds))
        if(width<=80) {
            assertTrue(trailingBounds.top>=markerBounds.bottom)
            assertTrue(title.top>=trailingBounds.bottom)
        }
        if(width==320){
            // The wide profile's default horizontal padding and unshrunk control.
            assertEquals(16, if (row.layoutDirection==View.LAYOUT_DIRECTION_RTL) width-markerBounds.right else markerBounds.left)
            assertEquals(16, if (row.layoutDirection==View.LAYOUT_DIRECTION_RTL) trailingBounds.left else width-trailingBounds.right)
        }
        // Reserve-only body visibility may differ, but all live structural
        // positions and the body slot's measured height must remain stable.
        return listOf(markerBounds,trailingBounds,relative(row,title),Rect(0,0,width,row.height))
    }
    private fun assertInside(root:ViewGroup,view:View){
        val bounds=relative(root,view)
        assertTrue("Bound $bounds outside ${root.width}×${root.height}",bounds.left>=0 && bounds.right<=root.width &&
            bounds.top>=0 && bounds.bottom<=root.height)
    }
    private fun relative(root:ViewGroup,view:View)=Rect(0,0,view.width,view.height).also{root.offsetDescendantRectToMyCoords(view,it)}
    private fun layout(root:View,width:Int){
        root.measure(exact(width),exact(640));root.layout(0,0,width,640)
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
    private fun withActivity(block:(Activity,FrameLayout)->Unit){
        val owner=Robolectric.buildActivity(Activity::class.java).setup().visible()
        val activity=owner.get()
        activity.applicationInfo.flags=activity.applicationInfo.flags or ApplicationInfo.FLAG_SUPPORTS_RTL
        try{
            val root=FrameLayout(activity)
            activity.setContentView(root)
            owner.windowFocusChanged(true)
            block(activity,root)
        }finally{owner.pause().stop().destroy()}
    }
}
