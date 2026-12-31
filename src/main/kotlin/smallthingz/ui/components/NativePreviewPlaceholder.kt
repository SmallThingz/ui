package smallthingz.ui.components

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.View
import kotlin.math.roundToInt

/**
 * Static visual geometry for as-yet unavailable content (e.g. a message body).
 * Does not block its parent or animate at display refresh, and can coexist with
 * actual metadata/content. The owner removes this view when the content arrives.
 */
class NativePreviewPlaceholder(
    context: Context,
    palette: NativeColorScheme,
    accessibleLabel: String,
    private val lines: Int = 3,
) : View(context) {
    init {
        require(lines in 1..6)
        require(accessibleLabel.isNotBlank())
        contentDescription = accessibleLabel
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
        accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE
        isClickable = false
        isFocusable = false
    }
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = palette.surfaceContainerHighest }

    fun bind(palette: NativeColorScheme, accessibleLabel: String) {
        require(accessibleLabel.isNotBlank())
        if (contentDescription != accessibleLabel) contentDescription = accessibleLabel
        if (paint.color != palette.surfaceContainerHighest) {
            paint.color = palette.surfaceContainerHighest
            invalidate()
        }
    }
    private fun dp(value: Int) = (value * resources.displayMetrics.density).roundToInt()
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = suggestedMinimumWidth
        val height = paddingTop + paddingBottom + lines * dp(12) + (lines - 1) * dp(8)
        setMeasuredDimension(resolveSize(width, widthMeasureSpec), resolveSize(height, heightMeasureSpec))
    }
    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val rowHeight = dp(12).toFloat()
        val gap = dp(8).toFloat()
        val availableWidth = (width - paddingLeft - paddingRight).coerceAtLeast(0).toFloat()
        val bottom = (height - paddingBottom).toFloat()
        val radius = dp(3).toFloat()
        val rtl = layoutDirection == LAYOUT_DIRECTION_RTL
        for (i in 0 until lines) {
            val y = paddingTop + i * (rowHeight + gap)
            if (y + rowHeight > bottom) break
            val lineWidth = availableWidth * when {
                i == lines - 1 -> .55f
                i % 2 == 1 -> .8f
                else -> .95f
            }
            val left = if (rtl) width - paddingRight - lineWidth else paddingLeft.toFloat()
            canvas.drawRoundRect(left, y, left + lineWidth, y + rowHeight, radius, radius, paint)
        }
    }
}
