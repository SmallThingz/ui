package smallthingz.ui.keyboard

import android.app.Activity
import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.View
import android.widget.LinearLayout
import java.util.IdentityHashMap
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.LooperMode
import smallthingz.ui.components.NativeThemeMode

@RunWith(RobolectricTestRunner::class)
@Config(application=Application::class,sdk=[35],qualifiers="w640dp-h480dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
class FaceRetainedBindingHostTest {
    private fun pixels(face:Face):Bitmap=Bitmap.createBitmap(face.width,face.height,Bitmap.Config.ARGB_8888).also{
        face.draw(Canvas(it))
    }
    private fun samePixels(a:Face,b:Face){
        val left=pixels(a);val right=pixels(b)
        try{assertTrue("retained key must match full reset",left.sameAs(right))}
        finally{left.recycle();right.recycle()}
    }
    private fun place(host:LinearLayout){
        host.measure(View.MeasureSpec.makeMeasureSpec(480,View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(64,View.MeasureSpec.EXACTLY))
        host.layout(0,0,480,64)
    }
    private fun oldCase(face:Face,up:Boolean,caps:Boolean){
        face.upper=up
        if(face.label=="Shift")face.bind(if(caps)"Caps lock" else "Shift",up)
        else face.text=if(up)face.label.uppercase() else face.label
    }
    @Test fun repeatedCaseRetainsDrawableAndAvoidsInvalidationAcrossLightDarkAndChangedStates(){
        for(mode in listOf(NativeThemeMode.LIGHT,NativeThemeMode.DARK)){
            val controller=Robolectric.buildActivity(Activity::class.java).setup()
            try{
                val activity=controller.get()
                activity.getSharedPreferences("keyboard",Context.MODE_PRIVATE).edit().putInt("theme",mode.ordinal).commit()
                val ui=Ui(activity)
                assertEquals(mode==NativeThemeMode.DARK,ui.dark)
                val host=LinearLayout(activity)
                activity.setContentView(host)
                val oldLetter=Face(ui,"a","@")
                val letter=Face(ui,"a","@")
                val oldShift=Face(ui,"Shift",function=true)
                val shift=Face(ui,"Shift",function=true)
                for(face in listOf(oldLetter,letter,oldShift,shift))host.addView(face,96,64)
                place(host)
                assertTrue(shift.isAttachedToWindow)
                for((up,caps) in listOf(false to false,true to false,true to true,false to false)){
                    oldCase(oldLetter,up,caps);oldCase(oldShift,up,caps)
                    letter.bindCase(up,caps);shift.bindCase(up,caps)
                    assertEquals(oldLetter.upper,letter.upper);assertEquals(oldLetter.text,letter.text)
                    assertEquals(oldLetter.contentDescription,letter.contentDescription)
                    assertEquals(oldShift.symbol,shift.symbol);assertEquals(oldShift.contentDescription,shift.contentDescription)
                    for(pressed in listOf(false,true)){
                        oldLetter.isPressed=pressed;letter.isPressed=pressed
                        oldShift.isPressed=pressed;shift.isPressed=pressed
                        samePixels(oldLetter,letter);samePixels(oldShift,shift)
                    }
                    val background=shift.background
                    val fullResets=IdentityHashMap<Any,Boolean>()
                    repeat(128){
                        shadowOf(letter).clearWasInvalidated()
                        shadowOf(shift).clearWasInvalidated()
                        shadowOf(oldLetter).clearWasInvalidated()
                        oldCase(oldLetter,up,caps);oldCase(oldShift,up,caps)
                        letter.bindCase(up,caps);shift.bindCase(up,caps)
                        fullResets[oldShift.background]=true
                        assertSame(background,shift.background)
                        assertTrue(shadowOf(oldLetter).wasInvalidated())
                        assertFalse(shadowOf(letter).wasInvalidated())
                        assertFalse(shadowOf(shift).wasInvalidated())
                    }
                    assertEquals(128,fullResets.size)
                    samePixels(oldShift,shift)
                }
                oldShift.isPressed=false;shift.isPressed=false
                val retained=shift.background
                shift.background=ColorDrawable(Color.MAGENTA)
                shift.bindCase(false,false)
                assertNotSame(retained,shift.background)
                samePixels(oldShift,shift)
                val rebound=shift.background
                shift.bind("Shift",false) // Generic reset still always creates a new owner.
                assertNotSame(rebound,shift.background)
                shift.bindCase(false,false)
                val beforeDetach=shift.background
                host.removeView(shift)
                assertFalse(shift.isAttachedToWindow)
                host.addView(shift,96,64)
                place(host)
                assertTrue(shift.isAttachedToWindow)
                shift.bindCase(false,false)
                assertNotSame(beforeDetach,shift.background)
                samePixels(oldShift,shift)
            }finally{controller.pause().stop().destroy()}
        }
    }
    @Test fun suggestionRetainsImmutableTextButUpdatesChangedVisualAndAccessibility(){
        val controller=Robolectric.buildActivity(Activity::class.java).setup()
        try{
            val activity=controller.get()
            val ui=Ui(activity)
            val host=LinearLayout(activity)
            activity.setContentView(host)
            val old=Face(ui,"",flat=true)
            val retained=Face(ui,"",flat=true)
            host.addView(old,120,64);host.addView(retained,120,64)
            place(host)
            for(value in listOf("example","another very long suggestion","")){
                old.text=value;old.contentDescription=value
                retained.bindSuggestion(value)
                assertEquals(old.text,retained.text);assertEquals(value,retained.contentDescription)
                samePixels(old,retained)
                repeat(128){
                    shadowOf(old).clearWasInvalidated()
                    shadowOf(retained).clearWasInvalidated()
                    old.text=value;old.contentDescription=value
                    retained.bindSuggestion(value)
                    assertTrue(shadowOf(old).wasInvalidated())
                    assertFalse(shadowOf(retained).wasInvalidated())
                }
            }
        }finally{controller.pause().stop().destroy()}
    }
}
