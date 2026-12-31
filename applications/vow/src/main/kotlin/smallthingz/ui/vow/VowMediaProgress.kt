package smallthingz.ui.vow

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.View
import smallthingz.ui.components.NativeColorScheme
import smallthingz.ui.components.NativeDefaultColorScheme
import smallthingz.ui.components.NativeSlider
import smallthingz.ui.components.NativeSliderStyle
import kotlin.math.ceil

private const val SEEK_TRACK_HEIGHT_DP = 14f

/** The autonomous forecast wakes at a physical pixel, independently of the
 * exact antialiased fractional edge rendered for native/input-driven updates. */
fun visibleMediaProgressPixels(width: Int, density: Float, fraction: Float): Int {
    if (width <= 0 || !fraction.isFinite() || fraction <= 0f) return 0
    if (fraction >= 1f) return width
    val marker = ceil(density).toInt().coerceIn(1, width)
    return maxOf(marker, (width * fraction).toInt()).coerceAtMost(maxOf(marker, width - 1))
}

private fun effectiveFilledWidth(width: Float, density: Float, fraction: Float): Float {
    if (width <= 0f || !fraction.isFinite() || fraction <= 0f) return 0f
    return (width * fraction.coerceAtMost(1f)).coerceAtLeast(density).coerceAtMost(width)
}

/** A scrubber with the shared slider's native range, focus and interaction ownership. */
class VowMediaSeekBar(context: Context, colors: NativeColorScheme) : NativeSlider(
    context, colors.settingsControls,
    NativeSliderStyle(
        trackHeightDp = SEEK_TRACK_HEIGHT_DP, thumbHeightDp = SEEK_TRACK_HEIGHT_DP,
        thumbWidthDp = 1f, pressedThumbWidthDp = 1f,
    ),
) {
    private val track = MediaProgressTrack(colors, resources.displayMetrics.density)

    private fun fractionAt(progress: Int): Float {
        val range = max.toLong() - min.toLong()
        return if (range > 0) ((progress.toLong() - min.toLong()).toDouble() / range).toFloat() else 0f
    }

    fun visualProgressPixel(progress: Int): Int = visibleMediaProgressPixels(
        width - paddingLeft - paddingRight, resources.displayMetrics.density, fractionAt(progress),
    )

    override fun onDraw(canvas: Canvas) {
        val fraction = fractionAt(progress)
        val trackHeight = SEEK_TRACK_HEIGHT_DP * resources.displayMetrics.density
        val top = paddingTop + (height - paddingTop - paddingBottom - trackHeight) / 2f
        track.draw(canvas, paddingLeft.toFloat(), top, (width - paddingRight).toFloat(), top + trackHeight,
            fraction, layoutDirection == LAYOUT_DIRECTION_RTL)
    }
}

/** A slim, read-only track. Elapsed and total time are exposed by the containing media row. */
class VowMediaProgress(context: Context, colors: NativeColorScheme) : View(context) {
    private val track = MediaProgressTrack(colors, resources.displayMetrics.density)
    private var fill = 0f

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun visualProgressPixel(fraction: Float): Int =
        visibleMediaProgressPixels(width, resources.displayMetrics.density, fraction)

    fun bind(fraction: Float) {
        if (fill == fraction) return
        // Same leading marker/filled geometry need not invalidate. Do not quantize
        // a caller's fractional update: existing antialiasing is part of the visual contract.
        val density = resources.displayMetrics.density
        val changed = effectiveFilledWidth(width.toFloat(), density, fill) !=
            effectiveFilledWidth(width.toFloat(), density, fraction)
        fill = fraction
        if (changed) invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        track.draw(canvas, 0f, 0f, width.toFloat(), height.toFloat(), fill,
            layoutDirection == LAYOUT_DIRECTION_RTL)
    }
}

/** The thin outline sits inside the capsule, underneath the advancing opaque fill. */
private class MediaProgressTrack(private val colors: NativeColorScheme, private val density: Float) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bounds = RectF()
    private val lip = RectF()
    private val capsule = Path()
    private val fillPath = Path()
    private var cachedFillWidth = -1f
    private var cachedRtl = false
    private var cachedFillValid = false
    private var radius = 0f
    private val stroke = ceil((colors.surfacePreset?.borderWidthDp
        ?: NativeDefaultColorScheme.THIN_OUTLINE_WIDTH_DP) * density)

    fun draw(canvas: Canvas, left: Float, top: Float, right: Float, bottom: Float, fraction: Float, rtl: Boolean) {
        if (bounds.left != left || bounds.top != top || bounds.right != right || bounds.bottom != bottom) {
            bounds.set(left, top, right, bottom)
            radius = minOf(bounds.width(), bounds.height()) / 2f
            capsule.rewind()
            cachedFillWidth = -1f
            if (!bounds.isEmpty) capsule.addRoundRect(bounds, radius, radius, Path.Direction.CW)
        }
        if (bounds.isEmpty) return
        val progress = if (fraction.isFinite()) fraction.coerceIn(0f, 1f) else 0f
        paint.style = Paint.Style.FILL
        if (progress < 1f) {
            paint.color = colors.background
            canvas.drawRoundRect(bounds, radius, radius, paint)

            val line = minOf(stroke, radius)
            if (line > 0f) {
                lip.set(bounds)
                lip.inset(line / 2f, line / 2f)
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = line
                paint.color = colors.border
                canvas.drawRoundRect(lip, radius - line / 2f, radius - line / 2f, paint)
            }
        }
        if (progress == 0f) return

        // Even a genuine nonzero position on a long track may occupy less than one pixel.
        // Keep that start visible without painting progress for an exact zero or unknown value.
        val filledWidth = effectiveFilledWidth(bounds.width(), density, progress)
        val save = canvas.save()
        try {
            canvas.clipRect(bounds)
            paint.style = Paint.Style.FILL
            paint.color = colors.primary
            if (filledWidth == bounds.width()) {
                canvas.drawRoundRect(bounds, radius, radius, paint)
            } else {
                // Draw the intersection so the moving edge receives the paint's antialiasing.
                if (cachedFillWidth != filledWidth || cachedRtl != rtl) {
                    cachedFillWidth = filledWidth
                    cachedRtl = rtl
                    val fillLeft = if (rtl) right - filledWidth else left
                    val fillRight = if (rtl) right else left + filledWidth
                    fillPath.rewind()
                    fillPath.addRect(fillLeft, top, fillRight, bottom, Path.Direction.CW)
                    cachedFillValid = fillPath.op(capsule, Path.Op.INTERSECT)
                }
                if (cachedFillValid) canvas.drawPath(fillPath, paint)
            }
        } finally {
            canvas.restoreToCount(save)
        }
    }
}
