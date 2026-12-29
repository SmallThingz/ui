package smallthingz.ui.keyboard

import android.graphics.Canvas
import android.graphics.Paint
import android.text.StaticLayout
import android.text.TextUtils
import android.view.ViewGroup
import android.widget.TextView

internal class ClipGrid(ui:Ui,private val wide:Boolean):ViewGroup(ui.ctx) {
    private val rule=Paint().apply {color=tint(ui.ink,.10f)}
    private val cellHeight=maxOf(context.dp(48),(context.dp(12)+android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP,36f,resources.displayMetrics)).toInt())
    private var columns=2
    override fun onMeasure(w:Int,h:Int) {
        val width=MeasureSpec.getSize(w)
        columns=if(wide)(width/context.dp(180)).coerceIn(3,4) else 2
        for(i in 0 until childCount) {
            val col=i%columns
            val size=(col+1)*width/columns-col*width/columns
            getChildAt(i).measure(MeasureSpec.makeMeasureSpec(size,MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(cellHeight,MeasureSpec.EXACTLY))
        }
        setMeasuredDimension(width,cellHeight*((childCount+columns-1)/columns))
    }
    override fun onLayout(changed:Boolean,l:Int,t:Int,r:Int,b:Int) {
        for(i in 0 until childCount) {
            val x=i%columns*width/columns
            val y=i/columns*cellHeight
            val card=getChildAt(i)
            card.layout(x,y,x+card.measuredWidth,y+cellHeight)
        }
    }
    override fun dispatchDraw(canvas:Canvas) {
        super.dispatchDraw(canvas)
        for(i in 0 until childCount) {
            val v=getChildAt(i)
            val right=v.right.toFloat()
            val bottom=v.bottom.toFloat()
            canvas.drawRect(v.left.toFloat(),bottom-1,right,bottom,rule)
            if(v.right<width)canvas.drawRect(right-1,v.top.toFloat(),right,bottom-1,rule)
        }
    }
}

// Reserve the action buttons' width on the first line only.
internal class ClipText(ui:Ui,private val actions:Int):TextView(ui.ctx) {
    private var preview:StaticLayout?=null
    private val inset=context.dp(7)
    override fun onSizeChanged(w:Int,h:Int,oldw:Int,oldh:Int) {
        super.onSizeChanged(w,h,oldw,oldh)
        preview=StaticLayout.Builder.obtain(text,0,text.length,paint,(w-2*inset).coerceAtLeast(1))
            .setIndents(null,intArrayOf(actions,0)).setIncludePad(false)
            .setMaxLines(2).setEllipsize(TextUtils.TruncateAt.END).build()
    }
    override fun onDraw(canvas:Canvas) {
        val layout=preview ?: return
        paint.color=currentTextColor
        canvas.save()
        canvas.translate(inset.toFloat(),(height-2*layout.getLineBottom(0))*.5f)
        layout.draw(canvas)
        canvas.restore()
    }
}
