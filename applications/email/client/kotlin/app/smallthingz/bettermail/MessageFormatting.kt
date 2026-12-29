package app.smallthingz.bettermail

import android.graphics.Typeface
import android.text.Spannable
import android.text.TextPaint
import android.text.TextUtils
import android.text.style.MetricAffectingSpan
import androidx.core.widget.doOnTextChanged
import smallthingz.ui.components.NativeTextField
import java.util.regex.Pattern

private val emphasis = Pattern.compile("""(\*\*|~~|\*|`)(?!\s)([^*~`\r\n]+?)(?<!\s)\1""")

private class Emphasis(private val marker: String) : MetricAffectingSpan() {
    override fun updateMeasureState(paint: TextPaint) {
        when (marker) {
            "**" -> paint.isFakeBoldText = true
            "*" -> paint.textSkewX = -0.25f
            "~~" -> paint.isStrikeThruText = true
            "`" -> paint.typeface = Typeface.MONOSPACE
        }
    }
    override fun updateDrawState(paint: TextPaint) = updateMeasureState(paint)
}

// Keep the source editable. Never replace the buffer, cursor or IME composing spans.
internal fun NativeTextField.bindMessageFormatting() {
    doOnTextChanged { value, start, _, count ->
        val text = value as? Spannable ?: return@doOnTextChanged
        var line = start
        while (line > 0 && text[line - 1] != '\n') line--
        var end = start + count
        while (end < text.length && text[end] != '\n') end++
        text.getSpans(line, end, Emphasis::class.java).forEach(text::removeSpan)
        // Android's regex engine copies its input. Only copy affected lines.
        val base = line
        val matcher = emphasis.matcher(TextUtils.substring(text, base, end))
        while (line < end) {
            var stop = line
            while (stop < end && text[stop] != '\n') stop++
            if (text[line] != '>') {
                matcher.region(line - base, stop - base)
                while (matcher.find()) {
                    text.setSpan(Emphasis(matcher.group(1)!!), base + matcher.start(2), base + matcher.end(2),
                        Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
            }
            line = stop + 1
        }
    }
}
