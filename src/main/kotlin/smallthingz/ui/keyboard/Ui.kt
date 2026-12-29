package smallthingz.ui.keyboard

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.widget.*
import smallthingz.ui.components.*
import smallthingz.ui.common.*

fun Context.dp(n: Int) = (resources.displayMetrics.density * n + .5f).toInt()
fun Context.themeMode()=NativeThemeMode.entries.getOrNull(
    getSharedPreferences("keyboard",Context.MODE_PRIVATE).getInt("theme",0)
) ?: NativeThemeMode.SYSTEM
fun Context.isDark()=themeMode().isDark(resources.configuration)
fun tint(color:Int,alpha:Float)=Color.argb((alpha*255).toInt(),Color.red(color),Color.green(color),Color.blue(color))
open class Label(ctx:Context):TextView(ctx) {
    override fun scrollTo(x:Int,y:Int)=super.scrollTo(0,0)
    override fun onDraw(canvas:android.graphics.Canvas) {
        if(text.isEmpty()) return
        val glyph=paint
        glyph.color=currentTextColor
        val center=gravity and Gravity.HORIZONTAL_GRAVITY_MASK==Gravity.CENTER_HORIZONTAL
        glyph.textAlign=if(center) android.graphics.Paint.Align.CENTER else android.graphics.Paint.Align.LEFT
        val room=(width-paddingLeft-paddingRight-context.dp(4)).coerceAtLeast(1).toFloat()
        val label=android.text.TextUtils.ellipsize(text,glyph,room,android.text.TextUtils.TruncateAt.END)
        val baseline=(height+paddingTop-paddingBottom-glyph.ascent()-glyph.descent())*.5f
        canvas.drawText(label.toString(),if(center) width*.5f else paddingLeft.toFloat(),baseline,glyph)
    }
}
class Ui(val ctx: Context) {
    val dark=ctx.isDark()
    val controls=ControlTheme.resolve(ctx,ctx.themeMode())
    val colors=controls.colors
    val paper=colors.background
    val ink=colors.ink
    val muted=colors.muted
    val panel=colors.background
    val functionKey=colors.surfaceContainerHighest
    val raised=colors.popupFill
    val line=colors.outlineVariant
    val keyFace=colors.field
    fun selector(labels:List<String>,index:Int,change:(Int)->Unit):android.view.View {
        val theme=NativeUiAppearance.Default.settingsSelectors.segmented
        val compact=theme.copy(insetDp=2f,choiceStyle=theme.choiceStyle.copy(minHeightDp=30f))
        return NativeSegmentedControl(ctx,colors.settingsControls,compact).apply {
            setOutlineWidth(0f)
            bind(labels.map {NativeChoice(it,it)},labels[index],colors.settingsControls)
            onSelectionRequest={id->change(labels.indexOf(id));true}
        }
    }
    val medium=Typeface.create("sans-serif-medium",Typeface.NORMAL)
    fun shape(fill:Int,radius:Int=6)=GradientDrawable().apply {
        cornerRadius=ctx.dp(radius).toFloat()
        setColor(fill)
    }
    fun ripple(fill:Int,fg:Int,radius:Int)=RippleDrawable(ColorStateList.valueOf(tint(fg,.16f)),shape(fill,radius),null)
    fun column() = LinearLayout(ctx).apply {
        orientation=LinearLayout.VERTICAL
        setBackgroundColor(paper)
    }
    fun key(label:String,main:Boolean=false,size:Int=18,action:()->Unit)=Label(ctx).apply {
        gravity=Gravity.CENTER
        textSize=size.toFloat()
        text=label
        typeface=medium
        isSingleLine=true
        ellipsize=android.text.TextUtils.TruncateAt.END
        setTextColor(if(main) paper else ink)
        background=if(main) ripple(ink,paper,6) else ripple(panel,ink,6)
        isFocusable=true
        setOnClickListener { action() }
    }
}
