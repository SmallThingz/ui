package smallthingz.ui.keyboard

import android.view.*
import android.widget.*
import smallthingz.ui.text.NativeEmojiFonts

private data class Emoji(val value:String,val name:String,val terms:String)
private var catalogue:List<Emoji>?=null

internal fun emojiGrid(ui:Ui,barHeight:Int,bodyHeight:Int,commit:(String)->Unit,back:()->Unit,delete:()->Unit):LinearLayout {
    val ctx=ui.ctx
    val all=catalogue ?: ctx.assets.open("mykb/emoji.tsv").bufferedReader().useLines { lines ->
        lines.map { line ->
            val (glyph,name,tags)=line.split('\t')
            Emoji(glyph,name,(name+" "+tags).lowercase().replace('-',' '))
        }.toList()
    }.also {catalogue=it}
    val root=ui.column()
    val bar=LinearLayout(ctx)
    root.addView(bar,-1,barHeight)
    val grid=GridView(ctx).apply {
        numColumns=GridView.AUTO_FIT
        columnWidth=ctx.dp(42)
        stretchMode=GridView.STRETCH_COLUMN_WIDTH
        isVerticalScrollBarEnabled=true
        selector=android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT)
    }
    var query=""
    var matches=all
    val adapter=object:BaseAdapter(){
        override fun getCount()=matches.size
        override fun getItem(i:Int)=matches[i]
        override fun getItemId(i:Int)=i.toLong()
        override fun getView(i:Int,recycled:View?,parent:ViewGroup):View {
            val item=getItem(i)
            return ((recycled as? TextView) ?: TextView(ctx).apply {
                gravity=Gravity.CENTER
                textSize=25f
                setTextColor(ui.ink)
                isSingleLine=true
                background=ui.ripple(ui.panel,ui.ink,6)
                layoutParams=AbsListView.LayoutParams(-1,ctx.dp(44))
            }).apply {text=NativeEmojiFonts.process(item.value);contentDescription=item.name}
        }
    }
    grid.adapter=adapter
    grid.setOnItemClickListener {_,_,i,_->commit(matches[i].value)}
    val results=FrameLayout(ctx)
    results.addView(grid,-1,-1)
    val empty=ui.key("No matches",false,14){}.apply {visibility=View.GONE}
    results.addView(empty,-1,-1)
    grid.emptyView=empty
    root.addView(results,-1,bodyHeight)
    val field=TextView(ctx).apply {
        textSize=15f
        setTextColor(ui.ink)
        isSingleLine=true
        gravity=Gravity.CENTER_VERTICAL
        hint="Search emoji"
        setHintTextColor(ui.muted)
        setPadding(ctx.dp(6),0,0,0)
    }
    fun key(name:String,action:()->Unit)=Face(ui,name,flat=true).apply {
        setOnClickListener {action()}
        bar.addView(this,ctx.dp(36),-1)
    }
    val clear=Face(ui,"Clear search",flat=true).apply {visibility=View.GONE}
    fun update(value:String) {
        query=value
        clear.visibility=if(value.isEmpty())View.GONE else View.VISIBLE
        field.text=value
        val terms=query.trim().split(' ').filter {it.isNotEmpty()}
        matches=if(terms.isEmpty()) all else all.filter {e->terms.all {it in e.terms}}
            .sortedBy {if(it.name.equals(query,true))0 else if(it.name.startsWith(query,true))1 else 2}
        adapter.notifyDataSetChanged()
        grid.setSelection(0)
    }
    val keyboard=ui.column().apply {visibility=View.GONE}
    val rowHeight=minOf(bodyHeight/5,(bodyHeight-ctx.dp(44)).coerceAtLeast(4)/4)
    root.addView(keyboard,-1,rowHeight*4)
    fun search(open:Boolean) {
        keyboard.visibility=if(open)View.VISIBLE else View.GONE
        results.layoutParams=results.layoutParams.apply {this.height=if(open)bodyHeight-4*rowHeight else bodyHeight}
    }
    key("Back"){if(keyboard.visibility==View.VISIBLE)search(false) else back()}
    key("Search"){search(keyboard.visibility!=View.VISIBLE)}
    bar.addView(field,LinearLayout.LayoutParams(0,-1,1f))
    field.setOnClickListener {search(true)}
    bar.addView(clear,ctx.dp(36),-1)
    clear.setOnClickListener {update("");search(false)}
    key("Delete"){if(keyboard.visibility==View.VISIBLE)update(query.dropLast(1)) else delete()}
    keyboard.searchKeys(ui,rowHeight,{query},::update){search(false)}
    return root
}

internal fun LinearLayout.searchKeys(ui:Ui,rowHeight:Int,value:()->String,update:(String)->Unit,done:()->Unit) {
    val ctx=ui.ctx
    fun LinearLayout.add(name:String,weight:Float=1f,action:()->Unit){
        addView(Face(ui,name,function=name.length>1).apply {setOnClickListener {action()}},LinearLayout.LayoutParams(0,-1,weight))
    }
    for(letters in Qwerty.letters) {
        val line=LinearLayout(ctx)
        val pad=(10-letters.length)*.5f
        if(pad>0)line.addView(Space(ctx),LinearLayout.LayoutParams(0,-1,pad))
        for(c in letters)line.add(c.toString()){if(value().length<48)update(value()+c)}
        if(pad>0)line.addView(Space(ctx),LinearLayout.LayoutParams(0,-1,pad))
        addView(line,-1,rowHeight)
    }
    addView(LinearLayout(ctx).apply {
        add("Space",5f){if(value().isNotEmpty() && !value().endsWith(' '))update(value()+" ")}
        add("Done",1.5f){done()}
    },-1,rowHeight)
}
