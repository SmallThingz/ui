package smallthingz.ui.keyboard

import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.widget.*
import smallthingz.ui.components.*
import smallthingz.ui.common.*

fun Context.dp(n: Int) = (resources.displayMetrics.density * n + .5f).toInt()
fun Context.isDark() = when(getSharedPreferences("keyboard",Context.MODE_PRIVATE).getInt("theme",0)) {
    1 -> false
    2 -> true
    else -> resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
}
private fun tone(color:Int):Int {
    val y=(Color.red(color)*299+Color.green(color)*587+Color.blue(color)*114)/1000
    return Color.argb(Color.alpha(color),y,y,y)
}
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
    private val palette=NativeUiAppearance.Default.resolveColorScheme(ctx,dark)
    val paper=tone(if(dark) palette.surfaceContainerLow else palette.surface)
    val ink=tone(palette.onSurface)
    val muted=tone(palette.onSurfaceVariant)
    private fun blend(a:Int,b:Int,f:Float):Int {
        val v=(Color.red(a)*(1-f)+Color.red(b)*f).toInt()
        return Color.rgb(v,v,v)
    }
    val panel=if(dark) palette.withDarkSurfaces(NativeDarkSurfaces.AMOLED).background else blend(paper,ink,.08f)
    val functionKey=blend(panel,ink,if(dark) .19f else .09f)
    val raised=tone(palette.surfaceContainerHighest)
    val line=tone(palette.outlineVariant)
    val keyFace=if(dark) blend(panel,ink,.125f) else tone(palette.surfaceContainerLowest)
    val colors=palette.copy(
        primary=ink,onPrimary=paper,primaryContainer=raised,onPrimaryContainer=ink,
        secondary=ink,onSecondary=paper,secondaryContainer=raised,onSecondaryContainer=ink,
        background=paper,onBackground=ink,surface=paper,onSurface=ink,surfaceVariant=raised,
        onSurfaceVariant=muted,surfaceTint=ink,outline=muted,outlineVariant=line,
        surfaceContainer=raised,surfaceContainerHigh=raised,surfaceContainerHighest=raised,
        surfaceContainerLow=paper,surfaceContainerLowest=paper,inverseSurface=ink,inverseOnSurface=paper
    )
    val controls by lazy { ControlTheme.resolve(ctx,dark).withColorScheme(colors) }
    fun grain(fill:Int=panel)=smallthingz.ui.graphics.NoiseDrawable(backgroundColor=fill)
    fun selector(labels:List<String>,index:Int,change:(Int)->Unit):android.view.View {
        val style=NativeChoiceStyle(radiusDp=9f,minHeightDp=36f,outlined=false,
            selectedTextRole=NativeTextRole.ON_ACCENT,normalTextRole=NativeTextRole.CONTENT)
        return NativeSegmentedChoice(ctx,colors.settingsControls,style,singleRow=true,fillRowHeight=true).apply {
            bind(labels.map {NativeChoice(it,it)},labels[index])
            onSelectionChange={change(labels.indexOf(it))}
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
