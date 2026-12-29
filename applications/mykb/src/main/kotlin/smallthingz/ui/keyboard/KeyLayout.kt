package smallthingz.ui.keyboard

import android.text.InputType.*
import android.view.*
import android.widget.*
import kotlin.math.roundToInt

data class ClipboardSearchMode(val open:Boolean=false,val typing:Boolean=false) {
    init { require(!typing || open) }
}

data class ClipboardPanel(
    val values:List<String>, val current:String, val remote:Boolean,
    val linked:Boolean, val newer:Boolean, val older:Boolean,
    val select:(Boolean)->Unit, val transfer:(String)->Unit,
    val page:(Int)->Unit, val query:String="", val onQuery:(String)->Unit={},
    val pasteSensitive:(()->Unit)?=null,
    val pins:Set<String> = emptySet(), val pin:((String)->Unit)?=null,
    val remove:(String)->Unit={},
    val searchMode:ClipboardSearchMode=ClipboardSearchMode(query.isNotEmpty(),query.isNotEmpty()),
    val onSearchMode:(ClipboardSearchMode)->Unit={}
)

class KeyLayout(
    private val board:Surface, private var h:Int, private val numbers:Boolean,
    private val wide:Boolean, private val floating:Boolean, private val secret:Boolean,
    private val predict:Boolean, private val action:String, private val choices:MutableList<Face>,
    private val onLetter:(Face)->Unit, private val press:(String)->Unit, private val insert:(String)->Unit,
    private val move:(Int)->Unit, private val accept:(Int)->Unit, private val commit:(String)->Unit,
    private val clipboard:()->ClipboardPanel
) {
    private val ui=board.ui
    private fun dp(n:Int)=ui.ctx.dp(n)
    private val extra get()=if(numbers) (h*.8f).roundToInt() else 0
    private fun row(height:Int=h)=LinearLayout(ui.ctx).also {board.addView(it,-1,height)}
    private fun LinearLayout.slot(v:View,w:Float=1f)=addView(v,LinearLayout.LayoutParams(0,-1,w))
    private fun LinearLayout.key(label:String,w:Float=1f,hints:String="",special:Boolean=false,flat:Boolean=false) {
        val k=Face(ui,label,hints,label==action,special,flat,tag=="bottom")
        if(k.letter || label=="Shift") onLetter(k)
        board.attach(k,{press(label)},insert,move)
        slot(k,w)
    }
    fun toolbar(mode:String,resizing:Boolean,baseHeight:Int,resize:(Float)->Int,done:()->Unit) {
        if(resizing) {
            val grip=board.resizeBar(baseHeight,h,if(numbers)4.8f else 4f,{scale ->
                h=resize(scale)
                for(i in (if(floating) 2 else 1) until board.childCount) {
                    val row=board.getChildAt(i)
                    row.layoutParams=row.layoutParams.apply {height=if(numbers && i==(if(floating) 2 else 1)) extra else h}
                }
            },done)
            board.addView(grip,-1,dp(if(wide)34 else 42))
            return
        }
        row(dp(if(wide)34 else 42)).apply {
            fun side(name:String) {
                key(name,flat=true)
                getChildAt(childCount-1).layoutParams=LinearLayout.LayoutParams(dp(32),-1)
            }
            side(if(mode=="Tools")"Back" else "Tools")
            repeat(3) { i ->
                val v=Face(ui,"",flat=true)
                v.setOnClickListener {accept(i)}
                if(i==1) v.typeface=ui.medium
                choices.add(v)
                slot(v)
            }
            side(if(secret)"Hide" else "Clipboard")
        }
    }
    fun drawer(mode:String) {
        if(mode=="Clipboard") {
            val data=clipboard()
            val dc=data.remote
            var query=data.query
            val gap=dp(2)
            val body=h*4+extra-2*gap
            val bar=row(dp(34)+2*gap)
            val clips=ui.column()
            val scroll=ScrollView(ui.ctx).apply { addView(clips) }
            board.addView(scroll,-1,body)
            val keyboard=ui.column().apply {visibility=View.GONE}
            val keyHeight=minOf(dp(35),body/6)
            board.addView(keyboard,-1,keyHeight*4)
            val field=TextView(ui.ctx).apply {
                hint="Search history"
                isSingleLine=true
                gravity=Gravity.CENTER_VERTICAL
                textSize=14f
                setTextColor(ui.ink)
                setHintTextColor(ui.muted)
                text=query
            }
            fun render() {
                clips.removeAllViews()
                scroll.scrollTo(0,0)
                val matches=data.values.filter {it.contains(query.trim(),ignoreCase=true)}
                if(dc && !data.linked) {
                    clips.addView(ui.key("Retry DC connection",false,15){data.select(true)},-1,dp(42))
                    return
                }
                if(query.isEmpty())data.pasteSensitive?.let { paste ->
                    clips.addView(ui.key("••••••••",false,15){paste();press("Back")}.apply {
                        contentDescription="Paste sensitive clipboard"
                        gravity=Gravity.CENTER_VERTICAL
                        setPadding(dp(10),0,0,0)
                    },-1,dp(36))
                }
                if(matches.isEmpty() && clips.childCount==0)clips.addView(ui.key(if(query.isBlank())"No recent text" else "No matches",false,14){},-1,dp(42))
                val grid=ClipGrid(ui,wide)
                clips.addView(grid,-1,-2)
                val button=dp(28)
                for(item in matches) {
                    val pinned=item in data.pins
                    val card=FrameLayout(ui.ctx).apply {
                        setBackgroundColor(tint(ui.ink,if(pinned).11f else .045f))
                    }
                    val line=ClipText(ui,if(data.pin==null)button else 2*button).apply {
                        text=item
                        maxLines=2
                        textSize=12f
                        setTextColor(ui.ink)
                        if(item==data.current)typeface=ui.medium
                        background=ui.ripple(0,ui.ink,0)
                        setOnClickListener {commit(item);press("Back")}
                        setOnLongClickListener {
                            val label=if(dc)"Copy to phone" else "Send to DC"
                            card.removeAllViews()
                            card.addView(ui.key(label,true,14){data.transfer(item);render()},-1,-1)
                            true
                        }
                    }
                    card.addView(line,-1,-1)
                    fun action(offset:Int)=FrameLayout.LayoutParams(button,button,Gravity.TOP or Gravity.RIGHT).apply {
                        rightMargin=offset
                    }
                    data.pin?.let { pin ->
                        card.addView(Face(ui,"Pin",flat=true).apply {
                            contentDescription=if(pinned)"Unpin" else "Pin"
                            if(pinned)background=ui.shape(tint(ui.ink,.13f),8) else alpha=.61f
                            setOnClickListener {pin(item)}
                        },action(button))
                    }
                    card.addView(Face(ui,"Remove",flat=true).apply {
                        contentDescription=if(dc)"Hide on phone" else "Remove"
                        alpha=.55f
                        setOnClickListener {data.remove(item)}
                    },action(0))
                    grid.addView(card)
                }
            }
            fun update(value:String) {
                query=value
                data.onQuery(value)
                field.text=value
                render()
            }
            fun side(name:String,action:()->Unit)=Face(ui,name,flat=true).apply {
                setOnClickListener {action()}
                bar.addView(this,dp(36),-1)
            }
            var searching=false
            val back=side("Back"){}
            if(dc && data.newer)side("Left"){data.page(-1)}
            val tabs=ui.selector(listOf("Phone","DC"),if(dc)1 else 0){data.select(it==1)}
            bar.addView(tabs,LinearLayout.LayoutParams(0,-1,1f).apply {setMargins(gap,gap,gap,gap)})
            bar.slot(field)
            if(dc && data.older)side("Right"){data.page(1)}
            val search=side("Search"){}
            val clear=side("Clear search"){update("")}
            side("Delete"){if(searching)update(query.dropLast(1)) else press("Delete")}
            fun searchMode(open:Boolean,typing:Boolean=open,notify:Boolean=true) {
                searching=open
                if(notify)data.onSearchMode(ClipboardSearchMode(open,typing))
                tabs.visibility=if(open)View.GONE else View.VISIBLE
                field.visibility=if(open)View.VISIBLE else View.GONE
                clear.visibility=field.visibility
                search.visibility=tabs.visibility
                keyboard.visibility=if(typing)View.VISIBLE else View.GONE
                scroll.layoutParams=scroll.layoutParams.apply {height=if(typing)body-4*keyHeight else body}
            }
            back.setOnClickListener {if(searching){update("");searchMode(false)}else press("Back")}
            search.setOnClickListener {searchMode(true)}
            field.setOnClickListener {searchMode(true)}
            keyboard.searchKeys(ui,keyHeight,{query},::update){searchMode(true,false)}
            searchMode(data.searchMode.open,data.searchMode.typing,notify=false)
            render()
        } else if(mode=="Emoji") {
            board.addView(emojiGrid(ui,dp(if(wide)34 else 42),4*h+extra,commit,{press("Back")},{press("Delete")}),-1,-2)
        } else for(labels in listOf(listOf("Voice","Emoji","Paste","Hide"),listOf("Undo","Redo","Left","Right"),
            listOf(if(floating)"Dock" else "Float","Resize","Picker","Settings"),listOf("Space","Delete"))) {
            row(h+extra/4+if(labels.first()=="Space") extra%4 else 0).apply {for(s in labels) if(!secret || s !in listOf("Clipboard","Voice","Emoji","Paste")) key(s,special=true)}
        }
    }
    fun keys(mode:String,variant:Int) {
        if(mode=="Num") {
            for(keys in listOf(listOf("1","2","3","Delete"),listOf("4","5","6","-"),listOf("7","8","9","."),listOf("?123","0","+",action))) {
                row().apply { keys.forEach {key(it,special=it.length>1)} }
            }
            return
        }
        val abc=mode=="ABC"
        if(numbers) row(extra).apply {
            Qwerty.digits.forEachIndexed {i,c->key(c.toString(),hints=Qwerty.top[i],flat=true)}
        }
        val rows=when(mode) {
            "=\\<" -> Qwerty.extended
            "?123" -> if(numbers) Qwerty.symbols else listOf(Qwerty.digits)+Qwerty.symbols.drop(1)
            else -> Qwerty.letters
        }
        var n=0
        rows.forEachIndexed {i,s->
            row().apply {
                if(i==1) slot(Space(context),.5f)
                if(i==2) key(if(abc)"Shift" else if(mode=="=\\<") "?123" else "=\\<",1.5f,special=true)
                for((j,c) in s.withIndex()) {
                    if(wide && abc && j==listOf(5,5,4)[i]) {
                        when(i) {
                            0 -> {key("Left",1.1f,special=true);key("Right",1.1f,special=true)}
                            1 -> if(predict) {key("Undo",1.1f,special=true);key("Redo",1.1f,special=true)} else key("Space",2.2f,special=true)
                            else -> key("Space",2.2f,special=true)
                        }
                    }
                    val hint=if(abc) Qwerty.alternate(n++,numbers) else ""
                    key(c.toString(),hints=hint)
                }
                if(i==1) slot(Space(context),.5f)
                if(i==2) key("Delete",1.5f,special=true)
            }
        }
        row().apply {
            tag="bottom"
            key(if(abc)"?123" else "ABC",1.5f,special=true)
            key(if(variant==TYPE_TEXT_VARIATION_EMAIL_ADDRESS)"@" else if(variant==TYPE_TEXT_VARIATION_URI)"/" else ",",hints=Qwerty.comma)
            key(if(secret)"Picker" else "Emoji",1.15f,special=true)
            key("Space",4.4f)
            key(".",hints=Qwerty.period)
            key(action,1.65f,special=true)
        }
    }
}
