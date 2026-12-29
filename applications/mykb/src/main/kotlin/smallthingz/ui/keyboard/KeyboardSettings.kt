package smallthingz.ui.keyboard
import android.app.Activity
import android.content.SharedPreferences
import android.widget.*
import smallthingz.ui.icons.*
import smallthingz.ui.common.*
import smallthingz.ui.components.*

class KeyboardSettings(private val activity:Activity,private val ui:Ui,private val prefs:SharedPreferences,about:(android.view.View)->Unit) {
    val scroll=ScrollView(activity)
    private val body=ui.column()
    private lateinit var group:NativeGroupLayout
    private fun dp(n:Int)=activity.dp(n)
    init { with(activity) {
        smallthingz.ui.graphics.NoiseTexture.prepare()
        val root=ui.column().apply {
            background=NativeUiAppearance.Default.backdrops.pageBackground(ui.colors)
            isFocusableInTouchMode=true
            if(android.os.Build.VERSION.SDK_INT>=29) isForceDarkAllowed=false
        }
        val density=resources.displayMetrics.density
        fun action(name:String,icon:MaterialRoundedIcon,click:()->Unit)=
            NativeThemedToolbarAction(activity,density,ui.colors,{root},name).apply {
                setGlyph(MaterialRoundedIconDrawable(icon,density,ui.ink),ui.ink)
                bindToolbarAction(density,ui.colors,true,NativeToolbarActionTone.NEUTRAL,click)
            }
        val logo=ImageView(activity).apply {
            setImageDrawable(activity.applicationInfo.loadIcon(activity.packageManager))
            contentDescription="About "+activity.applicationInfo.loadLabel(activity.packageManager)
            setOnClickListener {about(it)}
            isFocusable=true
            adjustViewBounds=true
            maxWidth=dp(40)
            maxHeight=dp(40)
        }
        root.addView(NativeCenteredTopBarLayout(activity,density,
            action("Back",MaterialRoundedIcon.ArrowBack){activity.finish()},logo,
            Space(activity)),-1,-2)
        scroll.isVerticalScrollBarEnabled=false
        body.background=null
        body.setPadding(dp(16),0,dp(16),dp(16))
        scroll.addView(body)
        root.addView(scroll,LinearLayout.LayoutParams(-1,0,1f))
        root.setOnApplyWindowInsetsListener { v,i ->
            v.setPadding(i.systemWindowInsetLeft,i.systemWindowInsetTop,i.systemWindowInsetRight,i.systemWindowInsetBottom)
            i
        }
        window.setBackgroundDrawable(NativeUiAppearance.Default.backdrops.windowBackground(ui.colors))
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
        })
    }
    fun holdDelay() {
        val row=NativeSettingsRow(activity,ui.colors.settingsControls)
        fun show(value:Int)=row.bind("Long press",value="$value ms")
        val initial=prefs.getInt("holdMs",250).coerceIn(150,750)
        show(initial)
        add(row)
        val slider=NativeSlider(activity,ui.colors.settingsControls).apply {
            contentDescription="Long press delay"
            max=24
            progress=(initial-150)/25
            setOnSeekBarChangeListener(object:SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar:SeekBar,n:Int,user:Boolean) {
                    val value=150+n*25
                    show(value)
                    if(user)prefs.edit().putInt("holdMs",value).apply()
                }
                override fun onStartTrackingTouch(bar:SeekBar){}
                override fun onStopTrackingTouch(bar:SeekBar){}
            })
        }
        group.addRow(slider,NativeGroupLayout.LayoutParams(-1,dp(48)).apply {
            marginStart=dp(16);marginEnd=dp(16)
        })
    }
    fun button(label:String,icon:MaterialRoundedIcon,detail:String?=null,action:()->Unit)=
        NativeSettingsRow(activity,ui.colors.settingsControls).apply {
            bind(label,detail=detail,icon=MaterialRoundedIconDrawable(icon,activity.resources.displayMetrics.density,ui.ink),onClick=action)
            add(this)
        }
    fun field(label:String,type:Int) = EditText(activity).apply {
            hint=label
            inputType=type
            isSaveEnabled=false
            setHintTextColor(ui.muted)
            setTextColor(ui.ink)
            highlightColor=ui.colors.settingsControls.textSelection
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
    fun themeSelector():NativeThemeSelector {
        val palette=ui.colors.settingsControls
        val controls=ui.controls
        lateinit var row:NativeThemeSelector
        row=NativeUiAppearance.Default.settingsSelectors.createThemeSelector(
            activity,palette,activity.themeMode(),controls.density,controls.fontResolver
        ) { mode ->
            if(mode==activity.themeMode()) false else {
                prefs.edit().putInt("theme",mode.ordinal).apply()
                row.bind(mode,palette,controls.density,controls.fontResolver)
                activity.recreate()
                true
            }
        }
        body.addView(row,LinearLayout.LayoutParams(-1,-2).apply {topMargin=dp(16)})
        return row
    }
}
