package smallthingz.ui.keyboard

import android.text.InputType.*
import android.view.*
import android.widget.*
import kotlin.math.roundToInt

data class ClipboardPanel(
    val values:List<String>, val current:String, val remote:Boolean,
    val linked:Boolean, val newer:Boolean, val older:Boolean,
    val select:(Boolean)->Unit, val transfer:(String)->Unit,
    val clear:()->Unit, val page:(Int)->Unit
)

class KeyLayout(
    private val board:Surface, private var h:Int, private val numbers:Boolean,
    private val wide:Boolean, private val floating:Boolean, private val secret:Boolean,
    private val predict:Boolean, private val action:String, private val choices:MutableList<Face>,
    private val onLetter:(Face)->Unit, private val press:(String)->Unit, private val insert:(String)->Unit,
    private val move:(Int)->Unit, private val accept:(Int)->Unit, private val commit:(String)->Unit,
    private val clipboard:()->ClipboardPanel, private val redraw:()->Unit
) {
    private val ui=board.ui
    private val prefs=ui.ctx.getSharedPreferences("keyboard",0)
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
    fun toolbar(resizing:Boolean,baseHeight:Int,resize:(Float)->Int,done:()->Unit) {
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
            side("Tools")
            repeat(3) { i ->
                val v=Face(ui,"",flat=true)
                if(predict) v.setOnClickListener {accept(i)}
                if(i==0) v.typeface=ui.medium
                choices.add(v)
                slot(v)
            }
            side(if(secret)"Hide" else "Clipboard")
        }
    }
    fun drawer(mode:String) {
        if(mode=="Clipboard") {
            val data=clipboard()
            val items=data.values
            val now=data.current
            val dcView=data.remote
            val clips=ui.column()
            val scroll=ScrollView(ui.ctx)
            scroll.addView(clips)
            row(h).apply {
                key("Back",flat=true)
                slot(ui.selector(listOf("Phone","DC"),if(dcView) 1 else 0){n->data.select(n==1)},3f)
                key("Delete",flat=true)
            }
            board.addView(scroll,-1,h*2+extra)
            if(dcView && !data.linked) clips.addView(ui.key("Pair DC through Centeral",true,15){press("Centeral")},-1,h)
            else if(items.isEmpty()) clips.addView(ui.key("No recent text",false,15){},-1,h)
            for(text in items) {
                val line=LinearLayout(ui.ctx)
                clips.addView(line,-1,h)
                line.slot(ui.key(text.replace('\n',' '),false,15) {
                    commit(text);press("Back")
                }.apply { setPadding(dp(12),0,dp(8),0); gravity=Gravity.CENTER_VERTICAL; if(text==now) typeface=android.graphics.Typeface.DEFAULT_BOLD },3.2f)
                line.slot(ui.key(if(dcView)"To phone" else "To DC",false,13){data.transfer(text)})
            }
            row().apply {
                key("ABC",special=true)
                if(dcView && data.newer) slot(ui.key("Newer",false,13){data.page(-1)})
                if(dcView && data.older) slot(ui.key("Older",false,13){data.page(1)})
                slot(ui.key("Clear",false,14){data.clear()})
                key("Centeral",1.3f,special=true)
            }
        } else if(mode=="Emoji") {
            val tabs=listOf("Faces","Hands","Things","Signs")
            val groups=listOf(
                "😀 😃 😄 😁 😆 🥹 😅 😂 🤣 🥲 😊 😇 🙂 🙃 😉 😌 😍 🥰 😘 😋 😛 😜 🤪 🤨 🧐 🤓 😎 🥳 😏 😒 😔 😢 😭 😡 🤯 🥺 😬 😴 🤔 🙄 😳 🤗 🫠 🫡 🤭 🤫 🫣 💀",
                "👋 🤚 ✌️ 👍 👎 👌 🤌 🤏 🤞 🫶 👏 🙌 🙏 🤝 💪 ✊ 👊 👈 👉 👆 👇 ☝️ 🤙 🖐️ 🫵 🫰 🤘 🤟 💅 👀 🧠 🫂",
                "🔥 ❤️ 💔 💕 💯 💫 ⭐ ✨ 🌙 ☀️ 🌈 🌊 🌸 🌻 🐶 🐱 🐻 🦊 🦋 🍕 🍔 🍟 🍰 ☕ 🥂 🎉 🎂 🎵 🎮 🚀 🚗 ✈️",
                "✔️ ❌ ❗ ❓ ‼️ ❣️ 🖤 🤍 💙 💜 💛 🧡 🩷 🩶 🔴 🔵 🟡 ⚪ ⚫ ✖️ ➕ ➖ ➗ ♾️ ➡️ ⬅️ ⬆️ ⬇️ ©️ ®️ ™️ ⚡")
            val group=prefs.getInt("emoji",0)
            row().apply {
                key("Back",flat=true)
                tabs.forEachIndexed {i,s->slot(ui.key(s,group==i,14){prefs.edit().putInt("emoji",i).apply();redraw()})}
                key("Delete",special=true)
            }
            val grid=ui.column()
            val scroll=ScrollView(ui.ctx);scroll.addView(grid);board.addView(scroll,-1,h*3+extra)
            for(values in groups[group].split(" ").chunked(8)) {
                val line=LinearLayout(ui.ctx);grid.addView(line,-1,h)
                for(value in values) line.slot(ui.key(value,false,23){commit(value)})
                repeat(8-values.size){line.slot(Space(ui.ctx))}
            }
        } else for(labels in listOf(listOf("Voice","Emoji","Paste","Hide"),listOf("Undo","Redo","Left","Right"),
            listOf(if(floating)"Dock" else "Float","Resize","Picker","Settings"),listOf("ABC","Space","Delete"))) {
            row(h+extra/4+if(labels.first()=="ABC") extra%4 else 0).apply {for(s in labels) if(!secret || s !in listOf("Clipboard","Voice","Emoji","Paste")) key(s,special=true)}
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
