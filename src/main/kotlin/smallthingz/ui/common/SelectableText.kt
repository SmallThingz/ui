package smallthingz.ui.common

import android.content.Context
import android.text.Spannable
import android.text.Spanned
import android.text.method.ArrowKeyMovementMethod
import android.text.style.ClickableSpan
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.widget.TextView
import smallthingz.ui.components.NativeText
import smallthingz.ui.components.NativeTextRole
import smallthingz.ui.components.nativeTextStyle
import smallthingz.ui.text.NativeTypographyRole

/** Platform text selection and span actions, using the same typography and palette as the rest of the screen. */
fun ScreenControls.selectableText(
    context: Context,
    value: CharSequence,
    role: NativeTypographyRole = NativeTypographyRole.BODY_LARGE,
    muted: Boolean = false,
) = NativeText(context, colors.pageControls, appearance.typography.nativeTextStyle(role),
    if (muted) NativeTextRole.MUTED else NativeTextRole.CONTENT).apply {
    setTextIsSelectable(true)
    setLinkTextColor(colors.primary)
    if (value is Spanned) movementMethod = SelectableLinks
    text = value
}

// LinkMovementMethod suppresses arbitrary selection. Let native selection handle long presses.
private object SelectableLinks : ArrowKeyMovementMethod() {
    override fun onTouchEvent(widget: TextView, buffer: Spannable, event: MotionEvent): Boolean {
        val tap = event.actionMasked == MotionEvent.ACTION_UP && !widget.hasSelection() &&
            event.eventTime - event.downTime < ViewConfiguration.getLongPressTimeout()
        val handled = super.onTouchEvent(widget, buffer, event)
        if (!tap || widget.hasSelection()) return handled
        val layout = widget.layout ?: return handled
        val x = event.x - widget.totalPaddingLeft + widget.scrollX
        val y = event.y.toInt() - widget.totalPaddingTop + widget.scrollY
        if (y !in 0 until layout.height) return handled
        val line = layout.getLineForVertical(y)
        if (x < layout.getLineLeft(line) || x > layout.getLineRight(line)) return handled
        val at = layout.getOffsetForHorizontal(line, x)
        val action = buffer.getSpans(at, at, ClickableSpan::class.java).firstOrNull() ?: return handled
        action.onClick(widget)
        return true
    }
}
