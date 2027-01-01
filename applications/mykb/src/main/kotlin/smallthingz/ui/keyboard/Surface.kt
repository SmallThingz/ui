package smallthingz.ui.keyboard

import android.content.Context
import android.graphics.*
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.StateListDrawable
import android.view.*
import android.widget.*
import smallthingz.ui.icons.*
import kotlin.math.*

private val lines = mapOf(
    "Pin" to "8 4 16 4 15 6 15 11 18 14 18 15 6 15 6 14 9 11 9 6 8 4;12 15 12 21",
    "Remove" to "7 7 17 17;7 17 17 7",
    "Space" to "4 10 4 16 20 16 20 10",
    "Shift" to "12 3 2 13 7 13 7 20 17 20 17 13 22 13 12 3",
    "Caps lock" to "12 2 2 12 7 12 7 17 17 17 17 12 22 12 12 2;7 21 17 21",
    "Delete" to "9 5 22 5 22 19 9 19 2 12 9 5;12 9 18 15;12 15 18 9",
    "Enter" to "21 5 21 14 4 14;9 9 4 14 9 19",
    "Next" to "3 12 18 12;12 6 18 12 12 18;21 5 21 19",
    "Send" to "3 3 22 12 3 21 6 12 3 3;6 12 21 12",
    "Search" to "15 15 21 21",
    "Clipboard" to "8 5 5 5 5 21 19 21 19 5 16 5;9 3 15 3 15 7 9 7 9 3;9 12 15 12;9 16 13 16",
    "Emoji" to "9 10 9 10.5;15 10 15 10.5;8 14 10 16 14 16 16 14",
    "Tools" to "4 7 20 7;4 17 20 17;9 4 9 10;15 14 15 20",
    "Voice" to "9 5 9 12 10 14 14 14 15 12 15 5 14 3 10 3 9 5;5 11 6 15 9 18 15 18 18 15 19 11;12 18 12 21",
    "Redo" to "15 5 21 11 15 17;21 11 10 11 6 12 4 15 4 19",
    "Left" to "15 5 8 12 15 19",
    "Right" to "9 5 16 12 9 19",
    "Hide" to "5 9 12 16 19 9"
).mapValues { (_,data) ->
    Path().apply {
        for(segment in data.split(';')) {
            val v=segment.split(' ').map(String::toFloat)
            moveTo(v[0],v[1])
            for(i in 2 until v.size step 2) lineTo(v[i],v[i+1])
        }
    }
}

class Face(val ui:Ui, val label:String, val hints:String="", val strong:Boolean=false,
           val function:Boolean=false, val flat:Boolean=false,val bottomRow:Boolean=false):View(ui.ctx) {
    private val icon=when(label) {
        "Settings" -> MaterialRoundedIcon.Settings
        "Back" -> MaterialRoundedIcon.ArrowBack
        "Clear search" -> MaterialRoundedIcon.Close
        "Undo" -> MaterialRoundedIcon.Undo
        "Done" -> MaterialRoundedIcon.Check
        "Centeral" -> MaterialRoundedIcon.Devices
        "Picker" -> MaterialRoundedIcon.SelectAll
        "Paste" -> MaterialRoundedIcon.ContentCopy
        else -> null
    }?.let {MaterialRoundedIconDrawable(it,resources.displayMetrics.density,ui.ink)}
    private val glyph=android.text.TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textAlign=Paint.Align.CENTER }
    private val currentTextColor get()=glyph.color
    var typeface:Typeface?
        get()=glyph.typeface
        set(value){glyph.typeface=value;invalidate()}
    var text:CharSequence=""
        set(value){field=value;invalidate()}
    private val pen=Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeJoin=Paint.Join.ROUND; strokeCap=Paint.Cap.ROUND }
    var upper=false
    var symbol=label
    val letter=label.length==1 && label[0] in 'a'..'z'
    private var retainedCase=false
    private var retainedShiftBackground:android.graphics.drawable.Drawable?=null
    private var capitalLabel:String?=null
    init {
        setWillNotDraw(false)
        contentDescription=label
        isClickable=true
        isFocusable=true
        typeface=if(function || flat) ui.medium else Typeface.DEFAULT
        glyph.textSize=resources.displayMetrics.density*when { flat -> 15f; label=="Space" -> 12f; label.length>1 -> 14f; else -> 23f }
        if(hints.isNotEmpty()) setPadding(0,context.dp(5),0,0)
        bind(label,strong)
    }
    fun bind(name:String,active:Boolean) {
        // The general bind is deliberately a full reset, even for the same
        // name/state. Only the explicit retained bindings below can skip work.
        retainedCase=false
        retainedShiftBackground=null
        symbol=name
        contentDescription=name
        text=when {icon!=null || name in lines -> ""; else -> name}
        glyph.color=when {name=="Shift" || name=="Caps lock"->ui.ink;active->ui.paper;name=="Space"->ui.muted;else->ui.ink}
        val radius=if(flat) 0 else 6
        val normal=when {active && name !in listOf("Shift","Caps lock")->ui.ink; flat->Color.TRANSPARENT; function->ui.functionKey; else->ui.keyFace}
        val states=StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_pressed),ui.shape(if(active) ui.muted else ui.line,radius))
            addState(intArrayOf(),ui.shape(normal,radius))
        }
        background=InsetDrawable(states,context.dp(2),context.dp(2),context.dp(2),if(bottomRow) 0 else context.dp(2))
    }
    /** Bind case on the same retained keyboard key. A new/detached or reset
     * owner receives the original full binding; unchanged state retains pixels.
     */
    fun bindCase(up:Boolean,caps:Boolean=false) {
        if(label=="Shift"){
            val name=if(caps) "Caps lock" else "Shift"
            if(retainedCase && upper==up && symbol==name && text is String && text.isEmpty() &&
                contentDescription is String && contentDescription==name && background===retainedShiftBackground)return
            upper=up
            bind(name,up)
            retainedShiftBackground=background
        }else{
            require(letter)
            val value=if(up) capitalLabel ?: label.uppercase().also{capitalLabel=it} else label
            if(retainedCase && upper==up && text is String && text==value)return
            upper=up
            text=value
        }
        retainedCase=true
    }
    /** Update immutable suggestion text and its accessible label together. */
    fun bindSuggestion(value:String) {
        if(text !is String || text!=value)text=value
        if(contentDescription !is String || contentDescription!=value)contentDescription=value
    }
    override fun onDetachedFromWindow() {
        retainedCase=false
        retainedShiftBackground=null
        super.onDetachedFromWindow()
    }
    private var waveform:FloatArray?=null
    private var processing=false
    fun voiceLevel(level:Float?) {
        processing=level!=null && level<0
        if(level==null)waveform=null
        else if(!processing){
            val bars=waveform ?: FloatArray(43).also {waveform=it}
            bars.copyInto(bars,0,1)
            bars[bars.lastIndex]=level.coerceIn(0f,1f)
        }
        invalidate()
    }
    override fun onDraw(canvas:Canvas) {
        if(processing || waveform!=null){
            val y=height*.5f
            val d=resources.displayMetrics.density
            val span=min(width-12*d,340*d).coerceAtLeast(0f)
            val start=(width-span)*.5f
            val t=(android.os.SystemClock.uptimeMillis()%1200)/1200f
            pen.color=ui.ink
            pen.style=Paint.Style.STROKE
            pen.strokeWidth=2*d
            if(processing){
                val end=start+span
                pen.color=ui.muted
                canvas.drawLine(start,y,end,y,pen)
                val x=start+span*.36f*(1-cos(2*PI*t).toFloat())
                pen.strokeWidth=4*d
                pen.color=ui.ink
                canvas.drawLine(x,y,x+span*.28f,y,pen)
            }else waveform?.let { bars->
                canvas.save()
                canvas.translate(start,y-12*d)
                canvas.scale(d,d)
                canvas.drawPath(lines.getValue("Voice"),pen.apply {strokeWidth=2f})
                canvas.restore()
                val step=(span-34*d)/bars.lastIndex
                pen.strokeWidth=min(3*d,step*.58f).coerceAtLeast(1f)
                bars.forEachIndexed {i,level->
                    val x=start+34*d+step*i
                    val pulse=(1+cos(2*PI*(t-i/12f)).toFloat())*.5f
                    val h=y*(.09f+.12f*pulse+.56f*sqrt(level))
                    canvas.drawLine(x,y-h,x,y+h,pen)
                }
            }
            postInvalidateOnAnimation()
            return
        }
        icon?.let {
            val r=min(context.dp(11),width/3)
            it.setTint(currentTextColor)
            it.setBounds(width/2-r,height/2-r,width/2+r,height/2+r)
            it.draw(canvas)
            return
        }
        if(text.isNotEmpty()) {
            val label=android.text.TextUtils.ellipsize(text,glyph,max(1,width-context.dp(3)).toFloat(),android.text.TextUtils.TruncateAt.END)
            canvas.drawText(label.toString(),width*.5f,(height+paddingTop-glyph.ascent()-glyph.descent())*.5f,glyph)
        }
        if(hints.isNotEmpty()) {
            pen.style=Paint.Style.FILL;pen.color=ui.muted
            pen.textSize=context.dp(10).toFloat();pen.textAlign=Paint.Align.RIGHT
            canvas.drawText(hints.take(1),width-context.dp(7).toFloat(),context.dp(15).toFloat(),pen)
        }
        val path=lines[symbol] ?: return
        pen.style=Paint.Style.STROKE;pen.color=currentTextColor;pen.strokeWidth=1.85f
        val scale=minOf(context.dp(23).toFloat(),width*.62f)/24
        canvas.save()
        canvas.translate(width*.5f-12*scale,height*.5f-12*scale)
        canvas.scale(scale,scale)
        if(symbol=="Emoji") canvas.drawCircle(12f,12f,9f,pen)
        if(symbol=="Search") canvas.drawCircle(10f,10f,7f,pen)
        if((symbol=="Shift" && upper) || symbol=="Caps lock") pen.style=Paint.Style.FILL_AND_STROKE
        canvas.drawPath(path,pen)
        canvas.restore()
    }
}

class Surface(val ui:Ui):LinearLayout(ui.ctx) {
    var scrub:((Int,Boolean,Boolean)->Unit)?=null
    var preview:((List<Pair<Double,Double>>,List<Long>)->Unit)?=null
    val times=mutableListOf<Long>()
    private var lastPreview=0L
    private var fingerX=0f
    private var fingerY=0f
    private val caption=Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign=Paint.Align.CENTER
        typeface=ui.medium
        textSize=context.dp(18).toFloat()
    }
    var glideWord=""
        private set
    var holdVoice:((Boolean,Boolean)->Unit)?=null
    var cancelGlide:(()->Unit)?=null
    fun showGlideWord(word:String) {
        if(!gliding)return
        glideWord=word
        invalidate()
    }
    private fun drawWord(canvas:Canvas) {
        if(glideWord.isEmpty())return
        val pad=context.dp(12).toFloat()
        val h=context.dp(38).toFloat()
        val radius=context.dp(8).toFloat()
        caption.textScaleX=1f
        val textWidth=caption.measureText(glideWord)
        val w=min(width.toFloat(),textWidth+2*pad)
        caption.textScaleX=((w-2*pad)/textWidth).coerceIn(.1f,1f)
        val left=(fingerX-w/2).coerceIn(0f,width-w)
        val top=(fingerY-context.dp(48)-h).coerceIn(0f,max(0f,height-h))
        caption.color=ui.raised
        canvas.drawRoundRect(left,top,left+w,top+h,radius,radius,caption)
        caption.color=ui.ink
        canvas.drawText(glideWord,left+w/2,top+(h-caption.ascent()-caption.descent())/2,caption)
    }
    var stroke:((List<Pair<Double,Double>>)->Unit)?=null
    private val points=mutableListOf<Face>()
    private val path=Path()
    private val paint=Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style=Paint.Style.STROKE; strokeWidth=context.dp(6).toFloat()
        strokeCap=Paint.Cap.ROUND;strokeJoin=Paint.Join.ROUND;color=tint(ui.ink,.48f)
    }
    var expected=""
    // Move only shared edges. Keep the middle 70% and all function keys stable.
    private fun target(key:Face,x:Float):Face {
        if(!key.letter || expected.isEmpty() || key.label in expected || key.width==0) return key
        val edge=min(x,key.width-x)/key.width
        if(edge<0 || edge>=.15f) return key
        val row=key.parent as ViewGroup
        val next=row.getChildAt(row.indexOfChild(key)+if(x<key.width/2) -1 else 1) as? Face ?: return key
        val rank=expected.indexOf(next.label)
        return if(next.letter && rank>=0 && edge<.15f-.035f*rank) next else key
    }
    private var first:Face?=null
    private var startX=0f
    private var startY=0f
    private var gliding=false
    private var glidePointer=-1
    private var drainingGlide=false
    private val trace=mutableListOf<Pair<Double,Double>>()
    private val screenTrace=FloatArray(640) // same bounded sample roster as trace/times
    private var bubble:TextView?=null
    private var popupLeft=0
    private var cell=0
    private var selected=0
    private var reverse=false
    private var alternatives=""
    private val prefs=context.getSharedPreferences("keyboard",Context.MODE_PRIVATE)
    init {
        orientation=VERTICAL
        setBackgroundColor(ui.panel)
        setPadding(context.dp(3),0,context.dp(3),0)
        isMotionEventSplittingEnabled=true
    }
    fun clear() {
        dismiss()
        points.clear()
        removeAllViews()
        stroke=null;preview=null;holdVoice=null;cancelGlide=null;glideWord=""
        first=null
        gliding=false
        glidePointer=-1
        drainingGlide=false
    }
    private fun tick() {
        if(prefs.getBoolean("haptic",true)) performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
    }
    private fun dismiss() {
        bubble?.let {overlay.remove(it)}
        bubble=null
    }
    private fun popup(key:Face,options:String) {
        dismiss()
        alternatives=options
        val x=key.left+(key.parent as View).left
        val y=key.top+(key.parent as View).top
        cell=minOf(width/options.length,maxOf(context.dp(38),key.width))
        val w=cell*options.length
        popupLeft=(x+key.width/2-cell/2).coerceIn(0,width-w)
        reverse=x+key.width/2>width/2
        if(reverse) popupLeft=(x+key.width/2+cell/2-w).coerceIn(0,width-w)
        selected=0
        val b=object:TextView(context) {
            val pen=Paint(Paint.ANTI_ALIAS_FLAG).apply {
                textAlign=Paint.Align.CENTER;textSize=context.dp(22).toFloat()
            }
            override fun onDraw(canvas:Canvas) {
                for((i,c) in options.withIndex()) {
                    val slot=if(reverse) options.lastIndex-i else i
                    if(i==selected && options.length>1) {
                        pen.color=ui.functionKey
                        val l=slot*cell.toFloat()
                        val inset=context.dp(2).toFloat()
                        val radius=context.dp(8)-inset
                        canvas.drawRoundRect(l+inset,inset,l+cell-inset,height-inset,radius,radius,pen)
                    }
                    pen.color=ui.ink
                    canvas.drawText(c.toString(),(slot+.5f)*cell,height*.5f-(pen.ascent()+pen.descent())*.5f,pen)
                }
            }
        }
        b.background=ui.shape(ui.raised,8)
        val h=context.dp(44)
        val top=maxOf(0,y-h)
        b.layout(popupLeft,top,popupLeft+w,top+h)
        overlay.add(b)
        bubble=b
    }
    fun attach(key:Face,action:()->Unit,alternate:(String)->Unit,move:(Int)->Unit) {
        if(key.letter) points.add(key)
        key.setOnClickListener {action()}
        var selectedKey=key
        var start=0f
        var consumed=false
        var picking=false
        var words=-1
        var pressedAt=0L
        var speaking=false
        var originY=0f
        val hold=object:Runnable {
            override fun run() {
                if(!key.isPressed || !key.isAttachedToWindow) return
                when {
                    key.label=="Space" && !consumed && holdVoice!=null -> {
                        speaking=true;consumed=true;tick()
                        key.bind("Voice",true)
                        holdVoice?.invoke(true,false)
                    }
                    key.label=="Delete" -> {consumed=true;action();key.postDelayed(this,if(android.os.SystemClock.uptimeMillis()-pressedAt>1350) 39 else 74)}
                    key.hints.isNotEmpty() -> {
                        first=null; picking=true;tick()
                        popup(key,if(key.upper) key.hints.uppercase() else key.hints)
                    }
                }
            }
        }
        key.setOnTouchListener { _,e ->
            when(e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    selectedKey=target(key,e.x)
                    key.isPressed=true;start=e.x;originY=e.y;consumed=false;picking=false;pressedAt=e.eventTime
                    tick()
                    if(key.letter) popup(selectedKey,selectedKey.text.toString())
                    words=-1
                    if(key.hints.isNotEmpty() || key.label=="Delete" || key.label=="Space" && holdVoice!=null) key.postDelayed(hold,prefs.getInt("holdMs",250).coerceIn(150,750).toLong())
                }
                MotionEvent.ACTION_MOVE -> when {
                    key.label=="Delete" && scrub!=null && !consumed -> {
                        val count=((start-e.x+context.dp(10))/context.dp(28)).toInt().coerceAtLeast(0)
                        if(count!=words && (count>0 || words>=0)) {
                            key.removeCallbacks(hold)
                            words=count
                            tick()
                            scrub?.invoke(count,false,false)
                        }
                    }
                    picking -> {
                        val shift=((e.x-start)/cell).roundToInt()
                        val index=if(reverse) -shift else shift
                        val next=index.coerceIn(0,alternatives.lastIndex)
                        if(next!=selected) {tick();selected=next;bubble?.invalidate()}
                    }
                    key.label=="Space" && !speaking -> {
                        if(hypot(e.x-start,e.y-originY)>context.dp(7))key.removeCallbacks(hold)
                        val delta=((e.x-start)/context.dp(9)).toInt()
                        if(delta!=0) {move(delta);consumed=true;start+=delta*context.dp(9)}
                    }
                }
                MotionEvent.ACTION_CANCEL,MotionEvent.ACTION_UP -> {
                    key.removeCallbacks(hold);key.isPressed=false;dismiss()
                    if(speaking){
                        speaking=false
                        key.bind("Space",false)
                        holdVoice?.invoke(false,e.actionMasked==MotionEvent.ACTION_CANCEL)
                    } else if(words>=0) scrub?.invoke(words,true,e.actionMasked==MotionEvent.ACTION_CANCEL)
                    else if(e.actionMasked==MotionEvent.ACTION_UP) {
                        if(picking) alternate(alternatives[selected].toString())
                        else if(!consumed) selectedKey.performClick()
                    }
                }
            }
            true
        }
    }
    private fun letterAt(x:Float,y:Float)=points.firstOrNull {
        val row=it.parent as View
        x-row.left>=it.left && x-row.left<it.right && y-row.top>=it.top && y-row.top<it.bottom
    }
    // Remove low-error interior samples in one bounded batch. The error is
    // measured against temporal interpolation (the recognizer uses time, not
    // arc length); retaining adjacent samples avoids compounded error within
    // one batch. Preserve start, actual tail and timestamps on every batch.
    private fun compactTrace() {
        val n=trace.size
        val error=DoubleArray(n)
        val span=LongArray(n)
        for(i in 1 until n-1){
            val a=trace[i-1];val b=trace[i];val c=trace[i+1]
            span[i]=times[i+1]-times[i-1]
            val t=if(span[i]>0) (times[i]-times[i-1]).toDouble()/span[i] else .5
            val dx=b.first-(a.first+(c.first-a.first)*t)
            val dy=b.second-(a.second+(c.second-a.second)*t)
            error[i]=dx*dx+dy*dy
        }
        val drop=BooleanArray(n)
        var count=0
        for(i in (1 until n-1).sortedWith(compareBy<Int>{error[it]}.thenBy{span[it]})){
            if(drop[i-1] || drop[i+1])continue
            drop[i]=true
            if(++count==80)break
        }
        var w=0
        for(i in 0 until n)if(!drop[i]){
            if(w!=i){
                trace[w]=trace[i];times[w]=times[i]
                screenTrace[2*w]=screenTrace[2*i];screenTrace[2*w+1]=screenTrace[2*i+1]
            }
            w++
        }
        trace.subList(w,n).clear();times.subList(w,n).clear()
        path.reset();path.moveTo(screenTrace[0],screenTrace[1])
        for(i in 1 until w)path.lineTo(screenTrace[2*i],screenTrace[2*i+1])
    }
    // Interpolate between measured key centers, including the split layout.
    private fun point(x:Float,y:Float,time:Long) {
        val row=points.minByOrNull {abs((it.parent as View).top+it.height*.5f-y)}?.parent as? View ?: return
        fun mid(k:Face)=row.left+k.left+k.width*.5
        withAdjacentKeys(points,{it.parent==row},::mid,x.toDouble()){left,right,index,count->
            val a=mid(left)
            val xx=(10-count)*.5+index-1+(x-a)/(mid(right)-a).coerceAtLeast(1.0)
            val top=points.first().parent as View
            if(trace.size>=320)compactTrace()
            val i=trace.size
            screenTrace[2*i]=x;screenTrace[2*i+1]=y
            if(i==0){path.reset();path.moveTo(x,y)}else path.lineTo(x,y)
            times.add(time)
            trace.add(xx to ((y-top.top)/top.height.toDouble()-.5))
        }
    }
    override fun dispatchTouchEvent(e:MotionEvent):Boolean {
        val action=e.actionMasked
        if(action==MotionEvent.ACTION_DOWN) {
            gliding=false;drainingGlide=false
            first=if(stroke!=null) letterAt(e.x,e.y) else null
            glidePointer=if(first!=null)e.getPointerId(0) else -1
            first?.let {
                startX=e.x;startY=e.y;trace.clear();times.clear();lastPreview=0;point(e.x,e.y,e.eventTime)
            }
        }
        // After the owning pointer finishes, swallow the rest of the canceled
        // child stream. Never turn a remaining finger into a new gesture.
        if(drainingGlide){
            if(action==MotionEvent.ACTION_UP || action==MotionEvent.ACTION_CANCEL)drainingGlide=false
            return true
        }
        // Before a glide begins, retain ordinary split multi-touch key input.
        if(e.pointerCount>1 && !gliding){first=null;glidePointer=-1}
        val initial=first
        val owner=if(glidePointer>=0)e.findPointerIndex(glidePointer) else -1
        if(initial!=null && owner>=0 && action==MotionEvent.ACTION_MOVE) {
            for(i in 0 until e.historySize){
                val x=e.getHistoricalX(owner,i);val y=e.getHistoricalY(owner,i)
                point(x,y,e.getHistoricalEventTime(i))
            }
            val x=e.getX(owner);val y=e.getY(owner)
            val next=letterAt(x,y)
            point(x,y,e.eventTime)
            if(!gliding && next!=null && hypot(x-startX,y-startY)>initial.width*1.35f) {
                gliding=true
                val cancel=MotionEvent.obtain(e)
                cancel.action=MotionEvent.ACTION_CANCEL
                super.dispatchTouchEvent(cancel);cancel.recycle()
            }
            if(gliding) {
                fingerX=x;fingerY=y
                if(e.eventTime-lastPreview>=32) {
                    lastPreview=e.eventTime
                    preview?.invoke(trace.toList(),times.toList())
                }
                invalidate()
            }
        }
        if(gliding) {
            val ownerUp=(action==MotionEvent.ACTION_UP || action==MotionEvent.ACTION_POINTER_UP) &&
                owner>=0 && owner==e.actionIndex
            val canceled=action==MotionEvent.ACTION_CANCEL || owner<0
            if(ownerUp || canceled) {
                gliding=false;first=null;glidePointer=-1
                drainingGlide=action!=MotionEvent.ACTION_UP && action!=MotionEvent.ACTION_CANCEL
                invalidate()
                if(ownerUp && !canceled){
                    for(i in 0 until e.historySize)
                        point(e.getHistoricalX(owner,i),e.getHistoricalY(owner,i),e.getHistoricalEventTime(i))
                    point(e.getX(owner),e.getY(owner),e.eventTime)
                    stroke?.invoke(trace.toList())
                }else cancelGlide?.invoke()
                glideWord=""
            }
            return true
        }
        if(action==MotionEvent.ACTION_UP || action==MotionEvent.ACTION_CANCEL){first=null;glidePointer=-1}
        return super.dispatchTouchEvent(e)
    }
    override fun dispatchDraw(canvas:Canvas) {
        super.dispatchDraw(canvas)
        if(gliding) {canvas.drawPath(path,paint);drawWord(canvas)}
    }
}


fun Surface.resizeBar(base:Int,initial:Int,rows:Float,change:(Float)->Unit,done:()->Unit):View {
    val line=LinearLayout(context)
    val grip=ui.key("Drag to resize",false,15){}
    var origin=0f
    var heightNow=initial
    var start=initial
    grip.setOnTouchListener { _,e ->
        when(e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {origin=e.rawY; start=heightNow}
            MotionEvent.ACTION_MOVE -> {
                val scale=((start+(origin-e.rawY)/rows)/base).coerceIn(.76f,1.42f)
                heightNow=(scale*base).roundToInt()
                change(scale)
            }
            MotionEvent.ACTION_CANCEL -> {heightNow=start;change(start.toFloat()/base)}
        }
        true
    }
    line.addView(ui.key("Reset",false,14){heightNow=base;change(1f)},context.dp(68),-1)
    line.addView(grip,LinearLayout.LayoutParams(0,-1,1f))
    line.addView(ui.key("Done",false,14,done),context.dp(68),-1)
    return line
}
