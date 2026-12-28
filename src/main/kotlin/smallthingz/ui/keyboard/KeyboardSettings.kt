package smallthingz.ui.keyboard
import android.app.Activity
import android.content.SharedPreferences
import android.widget.*
import smallthingz.ui.common.*
import smallthingz.ui.components.*

class KeyboardSettings(private val activity:Activity,private val ui:Ui,private val prefs:SharedPreferences,version:String) {
    val scroll=ScrollView(activity)
    private val body=ui.column()
    private lateinit var group:NativeGroupLayout
    private fun dp(n:Int)=activity.dp(n)
    init { with(activity) {
        smallthingz.ui.graphics.NoiseTexture.prepare()
        val root=ui.column().apply {
            background=ui.grain(ui.paper)
            isFocusableInTouchMode=true
            if(android.os.Build.VERSION.SDK_INT>=29) isForceDarkAllowed=false
        }
        val head=LinearLayout(this).apply {gravity=android.view.Gravity.CENTER_VERTICAL}
        val brand=TextView(this).apply {
            text=activity.applicationInfo.loadLabel(activity.packageManager)
            typeface=android.graphics.Typeface.DEFAULT_BOLD
            textSize=32f
            letterSpacing=-.04f
            setTextColor(ui.ink)
        }
        head.addView(brand,LinearLayout.LayoutParams(0,-2,1f))
        head.addView(TextView(this).apply { text=version; letterSpacing=.12f; textSize=11f; setTextColor(ui.muted) })
        root.addView(head,-1,dp(66))
        scroll.isVerticalScrollBarEnabled=false
        body.background=null
        scroll.addView(body)
        root.addView(scroll,LinearLayout.LayoutParams(-1,0,1f))
        root.setOnApplyWindowInsetsListener { v,i ->
            v.setPadding(dp(18)+i.systemWindowInsetLeft,i.systemWindowInsetTop,dp(18)+i.systemWindowInsetRight,i.systemWindowInsetBottom)
            i
        }
        setContentView(root)
    } }
    fun section(label:String):TextView {
        val heading=TextView(activity).apply {
            text=label
            textSize=16f
            typeface=ui.medium
            setTextColor(ui.ink)
            setPadding(dp(8),dp(22),dp(8),dp(9))
            isAccessibilityHeading=true
        }
        body.addView(heading)
        val recipe=NativeUiAppearance.Default.groupSurfaces.settingsGroup
        group=recipe.create(activity)
        recipe.bindImmediately(group,ui.colors)
        body.addView(group,-1,-2)
        return heading
    }
    private fun add(v:android.view.View,height:Int=0) {
        group.addRow(v,NativeGroupLayout.LayoutParams(-1,if(height>0) dp(height) else -2).apply {
            dividerTop=group.childCount>0
            if(height==48) {
                marginStart=dp(12)
                marginEnd=dp(12)
                topMargin=dp(8)
                bottomMargin=dp(8)
            }
        })
    }
    fun title(label:String,size:Int)=TextView(activity).apply {
        text=label
        textSize=size.toFloat()
        setTextColor(if(size==15) ui.ink else ui.muted)
        setPadding(dp(16),dp(12),dp(16),dp(8))
        add(this)
    }
    fun button(label:String,main:Boolean=false,action:()->Unit) {
        add(NativeSettingsRow(activity,ui.colors.settingsControls).apply {
            bind(label,value=if(main) "→" else "›",onClick=action)
        })
    }
    fun field(label:String,type:Int) = EditText(activity).apply {
            hint=label
            inputType=type
            isSaveEnabled=false
            setHintTextColor(ui.muted)
            setTextColor(ui.ink)
            highlightColor=tint(ui.ink,.22f)
            background=null
            setPadding(dp(16),dp(12),dp(16),dp(12))
            textSize=16f
            add(this,56)
        }
        fun toggle(name:String,key:String,default:Boolean=true,change:(Boolean)->Unit={}) {
            lateinit var toggle:ToggleRow
            toggle=ToggleRow(activity,ToggleState(name,prefs.getBoolean(key,default),true),ui.controls) { on ->
                prefs.edit().putBoolean(key,on).apply()
                toggle.bind(ToggleState(name,on,true),ui.controls)
                change(on)
            }
            add(toggle.view)
        }
        fun options(key:String,labels:List<String>,default:Int) {
            add(ui.selector(labels,prefs.getInt(key,default)) { n ->
                prefs.edit().putInt(key,n).apply()
                if(key=="theme") activity.recreate()
            },48)
        }
}
