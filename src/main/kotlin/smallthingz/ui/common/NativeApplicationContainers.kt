package smallthingz.ui.common

import android.content.Context
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView

open class NativeApplicationColumn(context: Context) : LinearLayout(context) {
    init { orientation = VERTICAL }
}

open class NativeApplicationContentHost(context: Context) : FrameLayout(context) {
    fun addHeader(header: View) = addView(header, LayoutParams(-1, -2))
}

class NativeApplicationFormScroll(context: Context) : ScrollView(context) {
    val body = NativeApplicationColumn(context)
    fun labeled(label: android.widget.TextView, field: View): View = NativeApplicationColumn(context).apply {
        field.id = View.generateViewId()
        label.labelFor = field.id
        addView(label)
        addView(field)
    }
    fun withReadout(label: View, field: View): View = NativeApplicationColumn(context).apply {
        addView(label)
        addView(field)
    }
    init { addView(body) }
    init {
        filterTouchesWhenObscured = true
        isSaveFromParentEnabled = false
        isVerticalScrollBarEnabled = false
    }
}

